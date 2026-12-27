//go:build linux || darwin

package main

import (
	"errors"
	"net"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"time"
)

var errProxySocket = errors.New("unavailable or unsafe proxy socket")

func validateProxySocketPath(path string) error {
	if !filepath.IsAbs(path) || strings.ContainsRune(path, 0) || filepath.Clean(path) != path || path == "/" || len(path) >= len(syscall.RawSockaddrUnix{}.Path) {
		return errors.New("-proxy-socket must be a clean absolute Unix socket path")
	}
	return nil
}

func owned(info os.FileInfo) bool {
	stat, ok := info.Sys().(*syscall.Stat_t)
	return ok && stat.Uid == uint32(os.Geteuid())
}

// Both processes use one unprivileged UID in a private directory. Only this
// directory is shared. Neither process needs to bind a TCP port to reach the other.
func listenProxySocket(path string) (net.Listener, error) {
	if err := validateProxySocketPath(path); err != nil {
		return nil, err
	}
	parent := filepath.Dir(path)
	info, err := os.Lstat(parent)
	if err != nil || !info.IsDir() || !owned(info) || info.Mode().Perm() != 0700 {
		return nil, errProxySocket
	}
	dir, err := os.Open(parent)
	if err != nil {
		return nil, errProxySocket
	}
	defer dir.Close()
	// Serialize stale-socket cleanup and bind. A live peer may already be
	// serving this path, including a previous process during a rolling restart.
	same, err := dir.Stat()
	if err != nil || !os.SameFile(same, info) || syscall.Flock(int(dir.Fd()), syscall.LOCK_EX|syscall.LOCK_NB) != nil {
		return nil, errProxySocket
	}
	if err := removeStaleProxySocket(path); err != nil {
		return nil, err
	}
	ln, err := net.ListenUnix("unix", &net.UnixAddr{Name: path, Net: "unix"})
	if err != nil {
		return nil, errProxySocket
	}
	if err := os.Chmod(path, 0600); err != nil {
		_ = ln.Close()
		return nil, errProxySocket
	}
	return ln, nil
}

func removeStaleProxySocket(path string) error {
	info, err := os.Lstat(path)
	if os.IsNotExist(err) {
		return nil
	}
	if err != nil || info.Mode()&os.ModeSocket == 0 || !owned(info) {
		return errProxySocket
	}
	conn, err := net.DialTimeout("unix", path, 500*time.Millisecond)
	if err == nil {
		_ = conn.Close()
		return errProxySocket
	}
	if !errors.Is(err, syscall.ECONNREFUSED) {
		return errProxySocket
	}
	current, err := os.Lstat(path)
	if err != nil || !os.SameFile(info, current) || os.Remove(path) != nil {
		return errProxySocket
	}
	return nil
}
