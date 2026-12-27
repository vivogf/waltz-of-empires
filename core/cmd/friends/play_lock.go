//go:build linux || darwin

package main

import (
	"errors"
	"os"
	"syscall"
)

const playLockSupported = true

// Lock the data directory inode, which stays put when state.json is replaced.
func lockPlayStore(path string) (*os.File, error) {
	info, err := os.Lstat(path)
	if err != nil || !info.IsDir() || !owned(info) || info.Mode().Perm()&0077 != 0 {
		return nil, playStorage
	}
	dir, err := os.Open(path)
	if err != nil {
		return nil, playStorage
	}
	current, err := dir.Stat()
	if err != nil || !os.SameFile(current, info) {
		dir.Close()
		return nil, playStorage
	}
	if err := syscall.Flock(int(dir.Fd()), syscall.LOCK_EX|syscall.LOCK_NB); err != nil {
		dir.Close()
		if errors.Is(err, syscall.EWOULDBLOCK) {
			return nil, playStoreInUse
		}
		return nil, playStorage
	}
	return dir, nil
}
