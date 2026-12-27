package main

import (
	"encoding/hex"
	"errors"
	"io"
	"net/http"
	"net/netip"
	"os"
	"strings"
	"time"
)

const hostedMaxOwnersFileSize = 64 * 1024

type hostedRateWindow struct {
	started  bool
	start    time.Time
	last     time.Time
	byPlayer map[fingerprint]int
	byAddr   map[netip.Addr]int
	global   int
}

func (w *hostedRateWindow) admit(now time.Time, player fingerprint, addr netip.Addr, playerLimit, addressLimit, globalLimit int, interval time.Duration) error {
	if !w.started {
		w.started = true
		w.start = now.Truncate(interval)
		w.last = now
		w.byPlayer = make(map[fingerprint]int)
		w.byAddr = make(map[netip.Addr]int)
		w.global = 0
	} else if now.Before(w.last) {
		return rateLimited
	} else if !now.Before(w.start.Add(interval)) {
		w.start = now.Truncate(interval)
		w.byPlayer = make(map[fingerprint]int)
		w.byAddr = make(map[netip.Addr]int)
		w.global = 0
	}
	w.last = now
	if w.byPlayer[player] >= playerLimit || w.byAddr[addr] >= addressLimit || w.global >= globalLimit {
		return rateLimited
	}
	w.byPlayer[player]++
	w.byAddr[addr]++
	w.global++
	return nil
}

type hostedAccess struct {
	createMode   string
	behindProxy  bool
	proxySocket  string
	owners       map[fingerprint]struct{}
	createWindow hostedRateWindow
	joinWindow   hostedRateWindow
	readWindow   hostedRateWindow
}

func newHostedAccess(createMode, ownersFile string, behindProxy bool) (*hostedAccess, error) {
	switch createMode {
	case "any":
		if ownersFile != "" {
			return nil, errors.New("hosted owners file must not be set")
		}
		return &hostedAccess{createMode: createMode, behindProxy: behindProxy}, nil
	case "allowlist":
		if ownersFile == "" {
			return nil, errors.New("hosted owners file is required")
		}
		owners, err := hostedReadOwners(ownersFile)
		if err != nil {
			return nil, err
		}
		return &hostedAccess{createMode: createMode, behindProxy: behindProxy, owners: owners}, nil
	default:
		return nil, errors.New("invalid hosted create mode")
	}
}

func hostedReadOwners(path string) (map[fingerprint]struct{}, error) {
	file, err := os.Open(path)
	if err != nil {
		return nil, errors.New("invalid hosted owners file")
	}
	defer file.Close()
	info, err := file.Stat()
	if err != nil || !info.Mode().IsRegular() || info.Mode().Perm()&0o077 != 0 || info.Size() > hostedMaxOwnersFileSize {
		return nil, errors.New("invalid hosted owners file")
	}
	data, err := io.ReadAll(io.LimitReader(file, hostedMaxOwnersFileSize+1))
	if err != nil || len(data) > hostedMaxOwnersFileSize {
		return nil, errors.New("invalid hosted owners file")
	}
	owners := make(map[fingerprint]struct{})
	for _, line := range strings.Split(string(data), "\n") {
		if line == "" {
			continue
		}
		if len(line) != 64 {
			return nil, errors.New("invalid hosted owner entry")
		}
		for i := 0; i < len(line); i++ {
			c := line[i]
			if !(c >= '0' && c <= '9' || c >= 'a' && c <= 'f') {
				return nil, errors.New("invalid hosted owner entry")
			}
		}
		var player fingerprint
		if _, err := hex.Decode(player[:], []byte(line)); err != nil {
			return nil, errors.New("invalid hosted owner entry")
		}
		owners[player] = struct{}{}
	}
	return owners, nil
}

func (h *hostedAccess) canCreate(player fingerprint) bool {
	if h == nil {
		return true
	}
	if h.createMode == "any" {
		return true
	}
	_, ok := h.owners[player]
	return ok
}

func (h *hostedAccess) clientAddr(req *http.Request) (netip.Addr, error) {
	if req == nil {
		return netip.Addr{}, badRequest
	}
	if h.behindProxy {
		if h.proxySocket != "" {
			addr, ok := unixLocalAddr(req)
			if !ok || addr.Name != h.proxySocket {
				return netip.Addr{}, badRequest
			}
		}
		values := req.Header.Values("X-Waltz-Client-IP")
		if len(values) != 1 {
			return netip.Addr{}, badRequest
		}
		addr, err := netip.ParseAddr(values[0])
		if err != nil || addr.Zone() != "" {
			return netip.Addr{}, badRequest
		}
		return addr.Unmap(), nil
	}
	addrPort, err := netip.ParseAddrPort(req.RemoteAddr)
	if err != nil {
		return netip.Addr{}, badRequest
	}
	addr := addrPort.Addr()
	if addr.Zone() != "" {
		return netip.Addr{}, badRequest
	}
	return addr.Unmap(), nil
}

func (h *hostedAccess) admitCreate(req *http.Request, player fingerprint, now time.Time) error {
	if h == nil {
		return nil
	}
	addr, err := h.clientAddr(req)
	if err != nil {
		return err
	}
	return h.createWindow.admit(now, player, addr, 4, 8, 24, time.Hour)
}

func (h *hostedAccess) admitJoin(req *http.Request, player fingerprint, now time.Time) error {
	if h == nil {
		return nil
	}
	addr, err := h.clientAddr(req)
	if err != nil {
		return err
	}
	return h.joinWindow.admit(now, player, addr, 8, 16, 120, time.Minute)
}

// Reads and same-request retries can reconstruct boards or write overdue positions.
func (h *hostedAccess) admitRoom(req *http.Request, player fingerprint, now time.Time) error {
	if h == nil {
		return nil
	}
	addr, err := h.clientAddr(req)
	if err != nil {
		return err
	}
	return h.readWindow.admit(now, player, addr, 90, 360, 5000, time.Minute)
}
