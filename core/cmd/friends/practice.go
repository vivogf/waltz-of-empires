package main

import (
	"encoding/hex"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"time"

	"github.com/zond/godip"
)

const practiceTTL = 30 * time.Minute

var practiceStorage = errors.New("cannot remove expired practice state")

type practiceRoom struct {
	Guest fingerprint
	Until int64
}

func validPracticeOptions(play, hosted, proxy bool, createMode, socket string) bool {
	return play && hosted && proxy && createMode == "any" && socket != ""
}

func (s *server) practice() bool { return s.play != nil && s.play.practice }

func (s *server) practiceCreation(cfg *expandConfig, claim json.RawMessage, owner fingerprint) error {
	if !s.practice() {
		if claim != nil {
			return badRequest
		}
		return nil
	}
	if cfg == nil || !cfg.inviteOnly || cfg.variant.ID != classical.ID || cfg.nation != godip.England || cfg.minutes != 5 {
		return badRequest
	}
	var guest string
	if json.Unmarshal(claim, &guest) != nil || !playID(guest, 64) {
		return badRequest
	}
	if _, err := hex.Decode(cfg.practiceGuest[:], []byte(guest)); err != nil ||
		cfg.practiceGuest == owner || cfg.practiceGuest == (fingerprint{}) {
		return badRequest
	}
	return nil
}

func (r room) validPracticeRoom() bool {
	if r.Practice == nil {
		return true
	}
	if r.Invite == nil || r.Expanded == nil || len(r.Expanded.Seats) < 1 || len(r.Expanded.Seats) > 2 ||
		r.Save.Variant != classical.ID || r.PhaseMillis != (5*time.Minute).Milliseconds() ||
		r.nation(0) != godip.England || r.Practice.Guest == (fingerprint{}) || r.Practice.Guest == r.owner() ||
		r.Practice.Until <= 0 || r.ExpiresAt > r.Practice.Until {
		return false
	}
	return len(r.Expanded.Seats) == 1 ||
		r.nation(1) == godip.France && r.Expanded.Seats[1].Player == r.Practice.Guest
}

func (r room) practiceExpired(now int64) bool {
	return r.Practice != nil && now >= r.Practice.Until
}

// Call with the room lock held, or before publishing a newly loaded store.
func (s *server) expirePracticeRooms(now int64) error {
	if !s.practice() {
		return nil
	}
	var firstErr error
	for _, r := range s.rooms {
		if r.practiceExpired(now) {
			if err := s.removePracticeRoom(r); err != nil && firstErr == nil {
				firstErr = err
			}
		}
	}
	return firstErr
}

func (s *server) removePracticeRoom(r room) error {
	// A chat request may already have captured the room. Revoke its access before
	// unlinking the only possible pair. Keep the room file until the chat removal
	// is durable, so a crash leaves enough information to retry the cleanup.
	s.chat.store.mu.Lock()
	defer s.chat.store.mu.Unlock()
	r.archived.Store(true)
	chatDir := filepath.Join(s.dir, "chat")
	if err := checkChatDir(chatDir); err == nil {
		if err := removePrivatePracticeFile(filepath.Join(chatDir, r.ID+"_0_1.json")); err != nil {
			return err
		}
		if err := syncDir(chatDir); err != nil {
			return err
		}
	} else if !os.IsNotExist(err) {
		return err
	}
	if err := removePrivatePracticeFile(filepath.Join(s.dir, r.ID+".json")); err != nil {
		return err
	}
	delete(s.rooms, r.ID)
	delete(s.roomBytes, r.ID)
	delete(s.roomModified, r.ID)
	return syncDir(s.dir)
}

func removePrivatePracticeFile(path string) error {
	info, err := os.Lstat(path)
	if os.IsNotExist(err) {
		return nil
	}
	if err != nil {
		return err
	}
	if !info.Mode().IsRegular() || info.Mode().Perm()&0077 != 0 {
		return practiceStorage
	}
	return os.Remove(path)
}
