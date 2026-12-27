package main

import (
	"errors"
	"io"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

const (
	closedInviteRetention = time.Hour
	finishedRoomRetention = 7 * 24 * time.Hour
)

var archiveUnavailable = errors.New("room archive unavailable")

type archivalCandidate struct {
	id     string
	at     int64
	invite bool
}

func (s *server) archivalCandidates(now int64) []archivalCandidate {
	var candidates []archivalCandidate
	for id, r := range s.rooms {
		at := r.ClosedAt
		if at == 0 {
			at = s.roomModified[id]
		}
		switch r.status(now) {
		case "expired":
			if now-r.ExpiresAt >= closedInviteRetention.Milliseconds() {
				candidates = append(candidates, archivalCandidate{id, r.ExpiresAt, true})
			}
		case "cancelled":
			if at > 0 && now-at >= closedInviteRetention.Milliseconds() {
				candidates = append(candidates, archivalCandidate{id, at, true})
			}
		case "finished":
			if at > 0 && now-at >= finishedRoomRetention.Milliseconds() {
				candidates = append(candidates, archivalCandidate{id, at, false})
			}
		}
	}
	sort.Slice(candidates, func(i, j int) bool {
		a, b := candidates[i], candidates[j]
		if a.invite != b.invite {
			return a.invite
		}
		if a.at != b.at {
			return a.at < b.at
		}
		return a.id < b.id
	})
	return candidates
}

func (s *server) makeRoomSpace(now int64) (bool, error) {
	open, _ := s.roomBudget(now)
	if open >= hostedOpenRoomLimit {
		return false, nil
	}
	var first error
	for _, candidate := range s.archivalCandidates(now) {
		if err := s.archiveRoom(s.rooms[candidate.id]); err != nil {
			if _, stillActive := s.rooms[candidate.id]; !stillActive {
				return false, err
			}
			if first == nil {
				first = err
			}
			continue
		}
		if s.canAddRoom(now) {
			return true, nil
		}
	}
	return false, first
}

func (s *server) archiveRoom(r room) error {
	root := filepath.Join(s.dir, "archive")
	dst := filepath.Join(root, r.ID)
	for _, dir := range []string{root, dst} {
		if err := makePrivateDir(dir); err != nil {
			return err
		}
	}
	srcFile := filepath.Join(s.dir, r.ID+".json")
	dstFile := filepath.Join(dst, r.ID+".json")
	if !privateRegularFile(srcFile) || r.archived == nil {
		return archiveUnavailable
	}

	// The auth check releases server.mu before touching chat. Serialize the move with
	// the chat writer and disable requests which already captured this room.
	s.chat.store.mu.Lock()
	defer s.chat.store.mu.Unlock()
	r.archived.Store(true)
	if err := renameIfAbsent(srcFile, dstFile); err != nil {
		r.archived.Store(false)
		return err
	}
	delete(s.rooms, r.ID)
	delete(s.roomBytes, r.ID)
	delete(s.roomModified, r.ID)

	err := errors.Join(syncDir(dst), syncDir(root), syncDir(s.dir))
	// Chat failures do not block room admission. Startup repairs sidecars left after
	// a crash or storage error, using only the bounded live chat directory.
	dir, files := s.activeChatFiles()
	for _, name := range files {
		base, _, _, _, valid := parseChatAddress(strings.TrimSuffix(name, ".json"))
		if valid && base == r.ID {
			moveArchivedChat(dir, name, dst)
		}
	}
	return err
}

func makePrivateDir(dir string) error {
	if err := os.Mkdir(dir, 0700); err != nil && !os.IsExist(err) {
		return err
	}
	return checkChatDir(dir)
}

func privateRegularFile(path string) bool {
	info, err := os.Lstat(path)
	return err == nil && info.Mode().IsRegular() && info.Mode().Perm()&0077 == 0
}

func renameIfAbsent(from, to string) error {
	if _, err := os.Lstat(to); !os.IsNotExist(err) {
		return archiveUnavailable
	}
	return os.Rename(from, to)
}

func (s *server) activeChatFiles() (string, []string) {
	dir := filepath.Join(s.dir, "chat")
	if checkChatDir(dir) != nil {
		return dir, nil
	}
	f, err := os.Open(dir)
	if err != nil {
		return dir, nil
	}
	defer f.Close()
	files, err := f.Readdirnames(chatMaxFiles + 1)
	if err != nil && !errors.Is(err, io.EOF) || len(files) > chatMaxFiles {
		return dir, nil
	}
	j := 0
	for _, name := range files {
		if filepath.Ext(name) == ".json" {
			files[j] = name
			j++
		}
	}
	return dir, files[:j]
}

func moveArchivedChat(fromDir, name, archiveDir string) {
	source := filepath.Join(fromDir, name)
	target := filepath.Join(archiveDir, "chat")
	if !privateRegularFile(source) || makePrivateDir(target) != nil {
		return
	}
	if renameIfAbsent(source, filepath.Join(target, name)) == nil {
		_ = syncDir(target)
		_ = syncDir(archiveDir)
		_ = syncDir(fromDir)
	}
}

func (s *server) reconcileArchivedChats() {
	root := filepath.Join(s.dir, "archive")
	if checkChatDir(root) != nil {
		return
	}
	source, files := s.activeChatFiles()
	for _, name := range files {
		id, _, _, _, valid := parseChatAddress(strings.TrimSuffix(name, ".json"))
		if !valid {
			continue
		}
		if _, active := s.rooms[id]; active {
			continue
		}
		roomDir := filepath.Join(root, id)
		if checkChatDir(roomDir) == nil && privateRegularFile(filepath.Join(roomDir, id+".json")) {
			moveArchivedChat(source, name, roomDir)
		}
	}
}
