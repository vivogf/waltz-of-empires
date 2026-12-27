//go:build linux || darwin

package main

import (
	"errors"
	"os"
	"strconv"
	"strings"
	"syscall"
)

// Called before serving requests, after loading the rooms and verifying the Practice mode.
func (s *server) cleanPracticeTemps() error {
	if !s.practice() || !s.play.state.Practice || s.play.lock == nil {
		return playPracticeModeMismatch
	}
	locked, err := s.play.lock.Stat()
	if err != nil {
		return err
	}
	store, err := os.OpenRoot(s.dir)
	if err != nil {
		return err
	}
	defer store.Close()
	current, err := store.Stat(".")
	if err != nil {
		return err
	}
	if !os.SameFile(locked, current) {
		return playPracticeModeMismatch
	}

	if err := removePracticeTemps(store, ".room-", hostedRoomBytes); err != nil {
		return err
	}
	for _, scope := range []struct {
		dir, prefix string
		maxBytes    int64
	}{
		{"chat", ".chat-", chatMaxFile},
		{playDirectory, ".moderation-", playMaxStateBytes},
	} {
		if err := cleanPracticeTempDir(store, scope.dir, scope.prefix, scope.maxBytes); err != nil {
			return err
		}
	}
	return nil
}

func cleanPracticeTempDir(store *os.Root, name, prefix string, maxBytes int64) error {
	info, err := store.Lstat(name)
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	if err != nil {
		return err
	}
	if !info.IsDir() || !owned(info) || info.Mode().Perm()&0077 != 0 {
		return nil
	}
	dir, err := store.OpenRoot(name)
	if err != nil {
		return err
	}
	defer dir.Close()
	current, err := dir.Stat(".")
	if err != nil {
		return err
	}
	if !os.SameFile(info, current) {
		return practiceStorage
	}
	return removePracticeTemps(dir, prefix, maxBytes)
}

func removePracticeTemps(root *os.Root, prefix string, maxBytes int64) error {
	dir, err := root.Open(".")
	if err != nil {
		return err
	}
	defer dir.Close()
	entries, err := dir.ReadDir(-1)
	if err != nil {
		return err
	}
	dirty := false
	for _, entry := range entries {
		suffix, ok := strings.CutPrefix(entry.Name(), prefix)
		if !ok || !entry.Type().IsRegular() {
			continue
		}
		// os.CreateTemp appends the canonical decimal representation of a uint32.
		n, err := strconv.ParseUint(suffix, 10, 32)
		if err != nil || strconv.FormatUint(n, 10) != suffix {
			continue
		}
		info, err := root.Lstat(entry.Name())
		if errors.Is(err, os.ErrNotExist) {
			continue
		}
		if err != nil {
			return err
		}
		unix, ok := info.Sys().(*syscall.Stat_t)
		if info.Mode() != 0600 || !owned(info) || !ok || unix.Nlink != 1 || info.Size() > maxBytes {
			continue
		}
		if err := root.Remove(entry.Name()); err != nil {
			return err
		}
		dirty = true
	}
	if dirty {
		return dir.Sync()
	}
	return nil
}
