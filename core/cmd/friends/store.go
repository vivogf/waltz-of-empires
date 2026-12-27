package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"slices"
	"sort"
	"sync"
	"sync/atomic"
	"time"

	"github.com/zond/godip"

	"greatpowers/core/internal/game"
)

const (
	hostedOpenRoomLimit  = 16
	hostedSavedRoomLimit = 64
	hostedRoomBytes      = 1 << 20
	hostedStoredBytes    = 24 << 20
)

// One local writer. Mutations work on a copy; only rename publishes a new
// room, so neither clients nor the timer can see a failed submission.
type server struct {
	mu            sync.Mutex
	rooms         map[string]room
	roomBytes     map[string]int64
	roomModified  map[string]int64
	dir           string
	phase, invite time.Duration
	now           func() time.Time
	hosted        *hostedAccess
	play          *playModeration
	chat          chatService
	lastDueRoom   string
}

func openServer(dir string, phase, invite time.Duration) (*server, error) {
	return openRoomStore(dir, phase, invite, false)
}

func openRoomStore(dir string, phase, invite time.Duration, bounded bool) (*server, error) {
	return openRoomStoreMode(dir, phase, invite, bounded, nil)
}

func openRoomStoreMode(dir string, phase, invite time.Duration, bounded bool, play *playModeration) (*server, error) {
	if dir == "" || phase < time.Second || invite < time.Second {
		return nil, fmt.Errorf("use -data with a private directory; timers must be at least 1s")
	}
	if err := os.MkdirAll(dir, 0700); err != nil {
		return nil, err
	}
	stat, err := os.Stat(dir)
	if err != nil {
		return nil, err
	}
	if !stat.IsDir() || stat.Mode().Perm()&0077 != 0 {
		return nil, fmt.Errorf("data directory must be private (0700)")
	}
	if _, err := os.Lstat(filepath.Join(dir, playDirectory)); play == nil && !errors.Is(err, os.ErrNotExist) {
		return nil, playRequiresMode
	}
	s := &server{dir: dir, phase: phase, invite: invite, rooms: map[string]room{}, roomBytes: map[string]int64{}, roomModified: map[string]int64{}, now: time.Now, play: play}
	files, err := os.ReadDir(dir)
	if err != nil {
		return nil, err
	}
	var stored int64
	codes := map[string]bool{}
	for _, f := range files {
		if filepath.Ext(f.Name()) != ".json" {
			continue
		}
		if bounded && len(s.rooms) >= hostedSavedRoomLimit {
			return nil, errors.New("too many hosted room files")
		}
		info, err := f.Info()
		if err != nil {
			return nil, err
		}
		if !info.Mode().IsRegular() || bounded && (info.Mode().Perm()&0077 != 0 || info.Size() > hostedRoomBytes || stored+info.Size() > hostedStoredBytes) {
			return nil, errors.New("invalid room file permissions or size")
		}
		data, err := readRoomFile(filepath.Join(dir, f.Name()), bounded)
		if err != nil {
			return nil, err
		}
		var r room
		if json.Unmarshal(data, &r) != nil || r.ID+".json" != f.Name() || !validStoredRoom(r) {
			return nil, fmt.Errorf("invalid room file")
		}
		if play != nil && r.Invite == nil {
			return nil, playLegacyStore
		}
		if (r.Practice != nil) != s.practice() {
			return nil, playPracticeModeMismatch
		}
		if r.Code != "" {
			if codes[r.Code] {
				return nil, errors.New("duplicate invitation code in room files")
			}
			codes[r.Code] = true
		}
		if _, err := r.restoreGame(); err != nil {
			return nil, fmt.Errorf("invalid stored position")
		}
		r.archived = &atomic.Bool{}
		s.rooms[r.ID] = r
		s.roomBytes[r.ID] = int64(len(data))
		s.roomModified[r.ID] = info.ModTime().UnixMilli()
		stored += int64(len(data))
	}
	if s.practice() {
		if err := s.cleanPracticeTemps(); err != nil {
			return nil, err
		}
		if err := s.expirePracticeRooms(s.now().UnixMilli()); err != nil {
			return nil, err
		}
	} else if bounded {
		s.reconcileArchivedChats()
	}
	return s, nil
}

func readRoomFile(path string, bounded bool) ([]byte, error) {
	if !bounded {
		return os.ReadFile(path)
	}
	file, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer file.Close()
	data, err := io.ReadAll(io.LimitReader(file, hostedRoomBytes+1))
	if err == nil && len(data) > hostedRoomBytes {
		err = errors.New("room file too large")
	}
	return data, err
}

func validStoredRoom(r room) bool {
	if !r.validInvite() || !r.validPracticeRoom() || !chatRoomID.MatchString(r.ID) || r.Save.Version != game.SaveFormat || r.PhaseMillis < 1000 || r.Step < 0 ||
		r.Code != "" && !roomCode.MatchString(r.Code) ||
		r.Step == 0 && r.Deadline != 0 || r.Save.Finished && r.Deadline != 0 ||
		r.Automatic && (r.Step == 0 || r.Deadline == 0) {
		return false
	}
	if r.Expanded == nil {
		return r.Save.Variant == classical.ID
	}
	entry := r.entry()
	if entry == nil || r.Save.Human != "" || !phaseMinutesAllowed(r.phaseMinutes()) ||
		r.PhaseMillis != int64(r.phaseMinutes())*time.Minute.Milliseconds() ||
		len(r.Expanded.Seats) < 1 || len(r.Expanded.Seats) > len(entry.Variant.Nations) ||
		r.Step == 0 && r.Invite == nil && len(r.Expanded.Seats) != 1 {
		return false
	}
	players := map[fingerprint]bool{}
	nations := map[godip.Nation]bool{}
	for _, seat := range r.Expanded.Seats {
		if seat.Player == (fingerprint{}) || players[seat.Player] || nations[seat.Nation] ||
			!entry.HasNation(seat.Nation) || seat.Accepted.Step < 0 || seat.Accepted.Step > r.Step {
			return false
		}
		players[seat.Player], nations[seat.Nation] = true, true
	}
	for nation := range r.Save.PendingOrders {
		if !nations[godip.Nation(nation)] {
			return false
		}
	}
	return true
}

func (s *server) commit(r room) error {
	if (r.Practice != nil) != s.practice() {
		return playPracticeModeMismatch
	}
	if r.Invite != nil && !validStoredRoom(r) {
		return errors.New("invalid invitation room")
	}
	f, err := os.CreateTemp(s.dir, ".room-")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	err = json.NewEncoder(f).Encode(r)
	var size int64
	if err == nil {
		info, statErr := f.Stat()
		err = statErr
		if err == nil {
			size = info.Size()
			if s.hosted != nil && size > hostedRoomBytes {
				err = errors.New("hosted room file too large")
			}
		}
	}
	if err == nil {
		err = f.Sync()
	}
	if closeErr := f.Close(); err == nil {
		err = closeErr
	}
	if err != nil {
		return err
	}
	if err = os.Rename(f.Name(), filepath.Join(s.dir, r.ID+".json")); err != nil {
		return err
	}
	s.rooms[r.ID] = r
	s.roomBytes[r.ID] = size
	s.roomModified[r.ID] = s.now().UnixMilli()
	return syncDir(s.dir)
}

func (s *server) roomBudget(now int64) (open int, reserved int64) {
	for id, r := range s.rooms {
		switch r.status(now) {
		case "waiting", "running":
			open++
			reserved += hostedRoomBytes
		default:
			reserved += s.roomBytes[id]
		}
	}
	return open, reserved
}

func (s *server) canAddRoom(now int64) bool {
	if s.hosted == nil {
		return true
	}
	open, reserved := s.roomBudget(now)
	return len(s.rooms) < hostedSavedRoomLimit && open < hostedOpenRoomLimit &&
		reserved+hostedRoomBytes <= hostedStoredBytes
}

func (s *server) create(player fingerprint, request string, now int64, cfg *expandConfig) (snapshot, error) {
	if !s.canAddRoom(now) {
		if s.practice() {
			return snapshot{}, roomLimit
		}
		canAdd, err := s.makeRoomSpace(now)
		if err != nil {
			return snapshot{}, err
		}
		if !canAdd {
			return snapshot{}, roomLimit
		}
	}
	r, err := newRoom(player, request, now, s.phase, s.invite, cfg)
	if err != nil {
		return snapshot{}, err
	}
	if s.practice() {
		r.Practice = &practiceRoom{Guest: cfg.practiceGuest, Until: now + practiceTTL.Milliseconds()}
		r.ExpiresAt = min(r.ExpiresAt, r.Practice.Until)
	}
	for _, other := range s.rooms {
		if r.Code == other.Code || r.ID == other.ID {
			return snapshot{}, fmt.Errorf("random id collision")
		}
	}
	if err = s.commit(r); err != nil {
		return snapshot{}, err
	}
	return r.view(0, now)
}

func (s *server) join(player fingerprint, code string, now int64, nation string, invited bool) (snapshot, error) {
	if !roomCode.MatchString(code) {
		return snapshot{}, notFound
	}
	for _, r := range s.rooms {
		if r.Code != code || r.practiceExpired(now) || r.Practice != nil && (r.Practice.Guest != player || nation != string(godip.France)) {
			continue
		}
		if r.Invite != nil && !invited {
			return snapshot{}, notFound
		}
		if r.Expanded == nil {
			if r.status(now) != "waiting" || r.owner() == player {
				return snapshot{}, notFound
			}
			if nation != "" && nation != string(powers[1]) {
				return snapshot{}, nationTaken
			}
			r.Players[1] = player
			r.start(now)
			if err := s.commit(r); err != nil {
				return snapshot{}, err
			}
			return r.view(1, now)
		}
		if s.hosted == nil {
			return snapshot{}, notFound
		}
		if nation == "" {
			return snapshot{}, badRequest
		}
		if err := s.expireRoom(r, now); err != nil {
			return snapshot{}, err
		}
		return s.joinExpanded(s.rooms[r.ID], player, nation, now)
	}
	return snapshot{}, notFound
}

func (s *server) joinExpanded(r room, player fingerprint, nation string, now int64) (snapshot, error) {
	status := r.status(now)
	if status == "expired" || status == "cancelled" {
		return snapshot{}, notFound
	}
	if seat := r.seat(player); seat >= 0 {
		if string(r.nation(seat)) != nation {
			return snapshot{}, nationTaken
		}
		return r.view(seat, now)
	}
	available := r.available(now)
	if len(available) == 0 {
		return snapshot{}, notFound
	}
	if !slices.Contains(available, nation) {
		return snapshot{}, nationTaken
	}
	seat := r.addSeat(expandedSeat{Player: player, Nation: godip.Nation(nation)})
	if status == "waiting" && r.Invite == nil {
		r.start(now)
	} else if r.Automatic {
		g, err := r.restoreGame()
		if err != nil {
			return snapshot{}, err
		}
		if r.needsOrders(g) {
			r.Automatic = false
			r.Deadline = now + r.PhaseMillis
		}
	}
	if err := s.commit(r); err != nil {
		return snapshot{}, err
	}
	return r.view(seat, now)
}

func (s *server) cancel(player fingerprint, id string, body []byte, now int64) (snapshot, error) {
	r, exists := s.rooms[id]
	if !exists || r.seat(player) != r.hostIndex() || r.Expanded != nil && s.hosted == nil {
		return snapshot{}, notFound
	}
	if trimmed := bytes.TrimSpace(body); len(trimmed) != 0 {
		var in struct{}
		if string(trimmed) == "null" || !decode(body, &in) {
			return snapshot{}, badRequest
		}
	}
	if r.Cancelled {
		return r.view(r.hostIndex(), now)
	}
	if status := r.status(now); status != "waiting" && status != "expired" {
		return snapshot{}, conflict
	}
	r.Cancelled = true
	r.ClosedAt = now
	r.Code, r.ExpiresAt = "", 0
	if err := s.commit(r); err != nil {
		return snapshot{}, err
	}
	return r.view(r.hostIndex(), now)
}

// A late order cannot slip between the deadline and a timer wakeup.
func (s *server) expireRoom(r room, now int64) error {
	if r.Deadline == 0 || now < r.Deadline || r.Expanded != nil && s.hosted == nil {
		return nil
	}
	g, err := r.restoreGame()
	if err != nil {
		return err
	}
	if r.missedDeadline(g) {
		return s.commit(r)
	}
	if err = r.resolve(g, now); err != nil {
		return err
	}
	return s.commit(r)
}

func (s *server) expire(now int64) error {
	first := s.expirePracticeRooms(now)
	due := []string{}
	for id, r := range s.rooms {
		if r.Deadline > 0 && r.Deadline <= now && (r.Expanded == nil || s.hosted != nil) && !r.practiceExpired(now) {
			due = append(due, id)
		}
	}
	sort.Strings(due)
	// A rotating budget leaves room for requests when several games time out together.
	at := sort.Search(len(due), func(i int) bool { return due[i] > s.lastDueRoom })
	for i := range min(2, len(due)) {
		id := due[(at+i)%len(due)]
		s.lastDueRoom = id
		if err := s.expireRoom(s.rooms[id], now); err != nil && first == nil {
			first = err
		}
	}
	return first
}
