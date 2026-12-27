package main

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"maps"
	"net/netip"
	"os"
	"path/filepath"
	"slices"
	"sync"
	"time"
)

const (
	playDirectory        = "moderation"
	playRulesVersion     = 1
	playReportRetention  = 30 * 24 * time.Hour
	playConsentRetention = 180 * 24 * time.Hour
	playMaxReports       = 512
	playMaxInstallations = 4096
	playMaxStateBytes    = 4 << 20
)

var (
	playStorage              = errors.New("Play moderation store unavailable")
	playStoreInUse           = errors.New("Play store is in use; stop the Play server before running moderation commands")
	playUnsupported          = errors.New("Play server and moderation commands require Linux or macOS")
	playLegacyStore          = errors.New("Play mode requires a new private data directory or an existing Play store")
	playRequiresMode         = errors.New("this data directory requires -hosted -play")
	playPracticeModeMismatch = errors.New("Play and practice require separate data directories")
	playRulesRequired        = problem{403, "chat_rules_required"}
	playChatBlocked          = problem{403, "chat_blocked"}
	playQueueFull            = problem{507, "moderation_capacity"}
)

type playModeration struct {
	mu          sync.Mutex
	dir         string
	lock        *os.File
	state       playState
	reportRate  hostedRateWindow
	nextCleanup time.Time
	practice    bool
}

type playState struct {
	Version  int                       `json:"version"`
	Practice bool                      `json:"practice,omitempty"`
	Accepted map[string]playAcceptance `json:"accepted"`
	Blocked  map[string]time.Time      `json:"blocked"`
	Reports  []playReport              `json:"reports"`
}

type playAcceptance struct {
	Version int       `json:"version"`
	At      time.Time `json:"at"`
}

type playReport struct {
	ID             string    `json:"id"`
	Pair           string    `json:"pair"`
	Reporter       string    `json:"reporter"`
	Target         string    `json:"target"`
	Seq            int       `json:"seq"`
	At             time.Time `json:"at"`
	UnverifiedText string    `json:"unverifiedText,omitempty"`
}

func openPlayModeration(data string, now time.Time, initialize bool) (*playModeration, error) {
	return openPlayModerationMode(data, now, initialize, false)
}

func openPlayModerationMode(data string, now time.Time, initialize, practice bool) (*playModeration, error) {
	if !playLockSupported {
		return nil, playUnsupported
	}
	if data == "" || initialize && os.MkdirAll(data, 0700) != nil || !playPrivateDirectory(data) {
		return nil, playStorage
	}
	lock, err := lockPlayStore(data)
	if err != nil {
		return nil, err
	}
	opened := false
	defer func() {
		if !opened {
			lock.Close()
		}
	}()
	dir := filepath.Join(data, playDirectory)
	m := &playModeration{dir: dir, lock: lock, practice: practice}
	if _, err := os.Lstat(dir); errors.Is(err, os.ErrNotExist) && initialize {
		entries, err := os.ReadDir(data)
		if err != nil {
			return nil, playStorage
		}
		if len(entries) != 0 {
			return nil, playLegacyStore
		}
		if err := os.Mkdir(dir, 0700); err != nil {
			return nil, playStorage
		}
		initial := playState{Version: 1, Practice: practice, Accepted: map[string]playAcceptance{}, Blocked: map[string]time.Time{}, Reports: []playReport{}}
		if err := m.save(initial); err != nil {
			return nil, err
		}
		if syncDir(data) != nil {
			return nil, playStorage
		}
	} else {
		state, err := readPlayState(dir)
		if err != nil {
			return nil, err
		}
		if state.Practice != practice {
			return nil, playPracticeModeMismatch
		}
		m.state = state
	}
	if err := m.cleanup(now); err != nil {
		return nil, err
	}
	opened = true
	return m, nil
}

func (m *playModeration) close() error { return m.lock.Close() }

func playPrivateDirectory(dir string) bool {
	info, err := os.Lstat(dir)
	return err == nil && info.IsDir() && info.Mode().Perm()&0077 == 0
}

func readPlayState(dir string) (playState, error) {
	var state playState
	path := filepath.Join(dir, "state.json")
	if !playPrivateDirectory(dir) || !privateRegularFile(path) {
		return state, playStorage
	}
	f, err := os.Open(path)
	if err != nil {
		return state, playStorage
	}
	defer f.Close()
	payload, err := io.ReadAll(io.LimitReader(f, playMaxStateBytes+1))
	if err != nil || len(payload) > playMaxStateBytes || !decode(payload, &state) || !state.valid() {
		return state, playStorage
	}
	return state, nil
}

func (state playState) valid() bool {
	return state.Version == 1 && state.Accepted != nil && state.Blocked != nil && state.Reports != nil &&
		len(state.Reports) <= playMaxReports && len(state.Blocked) <= playMaxInstallations && len(state.Accepted) <= playMaxInstallations
}

func playID(id string, length int) bool {
	return len(id) == length && !slices.ContainsFunc([]byte(id), func(c byte) bool {
		return !(c >= 'a' && c <= 'f' || c >= '0' && c <= '9')
	})
}

// The caller holds m.mu once the store is in use.
func (m *playModeration) save(state playState) error {
	payload, err := json.Marshal(state)
	if err != nil || len(payload) > playMaxStateBytes || !playPrivateDirectory(m.dir) {
		return playStorage
	}
	f, err := os.CreateTemp(m.dir, ".moderation-")
	if err != nil {
		return playStorage
	}
	defer os.Remove(f.Name())
	if _, err = f.Write(payload); err == nil {
		err = f.Sync()
	}
	if closeErr := f.Close(); err == nil {
		err = closeErr
	}
	if err != nil || os.Rename(f.Name(), filepath.Join(m.dir, "state.json")) != nil {
		return playStorage
	}
	m.state = state
	if syncDir(m.dir) != nil {
		return playStorage
	}
	return nil
}

func (m *playModeration) cleanup(now time.Time) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if now.Before(m.nextCleanup) {
		return nil
	}
	m.nextCleanup = now.Add(time.Hour)
	state := m.state
	state.Reports = slices.DeleteFunc(slices.Clone(state.Reports), func(report playReport) bool {
		return !now.Before(report.At.Add(playReportRetention))
	})
	state.Accepted = maps.Clone(state.Accepted)
	for id, agreement := range state.Accepted {
		if !now.Before(agreement.At.Add(playConsentRetention)) {
			delete(state.Accepted, id)
		}
	}
	if len(state.Reports) != len(m.state.Reports) || len(state.Accepted) != len(m.state.Accepted) {
		return m.save(state)
	}
	return nil
}

func (m *playModeration) accepted(player fingerprint, now time.Time) bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.acceptedLocked(hex.EncodeToString(player[:]), now)
}

func (m *playModeration) acceptedLocked(id string, now time.Time) bool {
	agreement, ok := m.state.Accepted[id]
	return ok && agreement.Version == playRulesVersion && now.Before(agreement.At.Add(playConsentRetention))
}

func (m *playModeration) accept(player fingerprint, now time.Time) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	id := hex.EncodeToString(player[:])
	if m.acceptedLocked(id, now) {
		return nil
	}
	state := m.state
	if _, exists := state.Accepted[id]; !exists && len(state.Accepted) >= playMaxInstallations {
		return playQueueFull
	}
	state.Accepted = maps.Clone(state.Accepted)
	state.Accepted[id] = playAcceptance{Version: playRulesVersion, At: now}
	return m.save(state)
}

func (m *playModeration) allowSend(player fingerprint, now time.Time) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	id := hex.EncodeToString(player[:])
	if _, blocked := m.state.Blocked[id]; blocked {
		return playChatBlocked
	}
	if !m.acceptedLocked(id, now) {
		return playRulesRequired
	}
	return nil
}

func (m *playModeration) admitReport(now time.Time, player fingerprint, address netip.Addr) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.reportRate.admit(now, player, address, 8, 24, 300, time.Hour)
}

func (m *playModeration) report(now time.Time, pair string, reporter, target fingerprint, seq int, text string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	state := m.state
	reporterID := hex.EncodeToString(reporter[:])
	for _, existing := range state.Reports {
		if existing.Pair == pair && existing.Reporter == reporterID && existing.Seq == seq {
			return nil
		}
	}
	if len(state.Reports) >= playMaxReports {
		return playQueueFull
	}
	var id [16]byte
	if _, err := rand.Read(id[:]); err != nil {
		return playStorage
	}
	state.Reports = append(slices.Clone(state.Reports), playReport{
		ID: hex.EncodeToString(id[:]), Pair: pair, Reporter: reporterID, Target: hex.EncodeToString(target[:]),
		Seq: seq, At: now, UnverifiedText: text,
	})
	return m.save(state)
}

func (m *playModeration) operate(command, target string, now time.Time, output io.Writer) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	state := m.state
	switch command {
	case "list":
		if target != "" {
			return errors.New("list does not take a target")
		}
		reports := slices.Clone(state.Reports)
		for i := range reports {
			reports[i].UnverifiedText = ""
		}
		return json.NewEncoder(output).Encode(map[string]any{"reports": reports, "blocked": state.Blocked})
	case "unblock":
		if !playID(target, 64) {
			return errors.New("unblock requires an installation fingerprint")
		}
		state.Blocked = maps.Clone(state.Blocked)
		delete(state.Blocked, target)
	case "block", "dismiss":
		index := slices.IndexFunc(state.Reports, func(report playReport) bool { return report.ID == target })
		if index < 0 {
			return errors.New("report not found")
		}
		if command == "dismiss" {
			state.Reports = slices.Delete(slices.Clone(state.Reports), index, index+1)
		} else {
			sender := state.Reports[index].Target
			if _, exists := state.Blocked[sender]; !exists && len(state.Blocked) >= playMaxInstallations {
				return playQueueFull
			}
			state.Blocked = maps.Clone(state.Blocked)
			state.Blocked[sender] = now
		}
	default:
		return errors.New("moderation commands are list, dismiss, block, unblock")
	}
	return m.save(state)
}
