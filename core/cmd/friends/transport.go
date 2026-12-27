package main

import (
	"crypto/subtle"
	"errors"
	"io"
	"net"
	"net/http"
	"net/netip"
	"os"
	"strconv"
)

const (
	accessHeader = "X-Waltz-Access"
	accessLength = 64
)

type transport struct {
	bind        netip.Addr
	port        int
	certFile    string
	keyFile     string
	useTLS      bool
	proxy       bool
	hosted      bool
	proxySocket string
	access      [accessLength]byte
}

func loadAccessFile(path string) ([accessLength]byte, error) {
	var token [accessLength]byte
	f, err := os.Open(path)
	if err != nil {
		return token, errors.New("cannot read access file")
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil {
		return token, errors.New("cannot read access file")
	}
	if !info.Mode().IsRegular() {
		return token, errors.New("access file must be a regular file")
	}
	if info.Mode().Perm()&0077 != 0 {
		return token, errors.New("access file must be private (no group or other permissions)")
	}
	data, err := io.ReadAll(io.LimitReader(f, accessLength+2))
	if err != nil {
		return token, errors.New("cannot read access file")
	}
	if len(data) == accessLength+1 && data[accessLength] == '\n' {
		data = data[:accessLength]
	}
	if len(data) != accessLength {
		return token, errors.New("access file must contain one 64-character lowercase hex line")
	}
	for _, b := range data {
		if (b < '0' || b > '9') && (b < 'a' || b > 'f') {
			return token, errors.New("access file must contain one 64-character lowercase hex line")
		}
	}
	copy(token[:], data)
	return token, nil
}

type transportOptions struct {
	bind                          string
	port                          int
	certFile, keyFile, accessFile string
	proxy, hosted                 bool
	proxySocket                   string
	bindSet, portSet              bool
}

func newTransport(o transportOptions) (transport, error) {
	if o.proxySocket != "" {
		if err := validateProxySocketPath(o.proxySocket); err != nil {
			return transport{}, err
		}
		if !o.proxy || !o.hosted {
			return transport{}, errors.New("-proxy-socket requires -hosted and -behind-proxy")
		}
		if o.certFile != "" || o.keyFile != "" || o.accessFile != "" {
			return transport{}, errors.New("-proxy-socket conflicts with -tls-cert, -tls-key and -access-file")
		}
		if o.bindSet || o.portSet {
			return transport{}, errors.New("-proxy-socket conflicts with -bind and -port")
		}
		return transport{proxy: true, hosted: true, proxySocket: o.proxySocket}, nil
	}
	addr, err := netip.ParseAddr(o.bind)
	if err != nil || addr.Zone() != "" {
		return transport{}, errors.New("-bind must be one numeric IP address")
	}
	if o.port < 1 || o.port > 65535 {
		return transport{}, errors.New("-port must be between 1 and 65535")
	}
	addr = addr.Unmap()
	if o.proxy && (!addr.IsLoopback() || o.certFile != "" || o.keyFile != "") {
		return transport{}, errors.New("-behind-proxy requires a loopback binding without direct TLS flags")
	}
	useTLS := !o.proxy && (!addr.IsLoopback() || o.certFile != "" || o.keyFile != "")
	t := transport{bind: addr, port: o.port, certFile: o.certFile, keyFile: o.keyFile,
		useTLS: useTLS, proxy: o.proxy, hosted: o.hosted}
	if useTLS && (o.certFile == "" || o.keyFile == "") {
		return transport{}, errors.New("direct HTTPS requires -tls-cert and -tls-key")
	}
	protected := useTLS || o.proxy
	if o.hosted {
		if !protected || o.accessFile != "" {
			return transport{}, errors.New("-hosted requires HTTPS and does not use -access-file")
		}
		return t, nil
	}
	if protected {
		if o.accessFile == "" {
			return transport{}, errors.New("private HTTPS requires -access-file")
		}
		t.access, err = loadAccessFile(o.accessFile)
		return t, err
	}
	if o.accessFile != "" {
		return transport{}, errors.New("-access-file requires HTTPS")
	}
	return t, nil
}

func (t transport) listenAddr() string {
	if t.proxySocket != "" {
		return t.proxySocket
	}
	return net.JoinHostPort(t.bind.String(), strconv.Itoa(t.port))
}

func unixLocalAddr(r *http.Request) (*net.UnixAddr, bool) {
	if r == nil {
		return nil, false
	}
	addr, ok := r.Context().Value(http.LocalAddrContextKey).(*net.UnixAddr)
	return addr, ok && addr != nil && (addr.Net == "" || addr.Net == "unix")
}

func (t transport) viaProxySocket(r *http.Request) bool {
	addr, ok := unixLocalAddr(r)
	return t.proxySocket != "" && ok && addr.Name == t.proxySocket
}

func localPeer(r *http.Request) bool {
	if _, ok := unixLocalAddr(r); ok {
		return true
	}
	return loopbackPeer(r)
}

func (t transport) authorized(value string) bool {
	var candidate [accessLength]byte
	copy(candidate[:], value)
	sameLength := subtle.ConstantTimeEq(int32(len(value)), accessLength)
	sameValue := subtle.ConstantTimeCompare(candidate[:], t.access[:])
	return sameLength&sameValue == 1
}

func loopbackPeer(r *http.Request) bool {
	peer, err := netip.ParseAddrPort(r.RemoteAddr)
	return err == nil && peer.Addr().Unmap().IsLoopback()
}

func withLocalHealth(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/healthz" {
			next.ServeHTTP(w, r)
			return
		}
		w.Header().Set("Cache-Control", "no-store")
		if r.Method != "GET" || !localPeer(r) || len(r.Header.Values("X-Forwarded-Proto")) != 0 ||
			len(r.Header.Values("X-Waltz-Client-IP")) != 0 {
			w.WriteHeader(http.StatusNotFound)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	})
}

func (t transport) secureRequest(r *http.Request) bool {
	if t.proxySocket != "" {
		proto := r.Header.Values("X-Forwarded-Proto")
		return t.viaProxySocket(r) && len(proto) == 1 && proto[0] == "https"
	}
	if !t.proxy {
		return r.TLS != nil
	}
	proto := r.Header.Values("X-Forwarded-Proto")
	return loopbackPeer(r) && len(proto) == 1 && proto[0] == "https"
}

func (t transport) wrap(next http.Handler) http.Handler {
	if !t.useTLS && !t.proxy {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			if _, _, chat := chatRoute(r.URL.Path); chat {
				writeReply(w, nil, notFound)
				return
			}
			next.ServeHTTP(w, r)
		})
	}
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		access := r.Header.Values(accessHeader)
		if !t.secureRequest(r) || !t.hosted && (len(access) != 1 || !t.authorized(access[0])) {
			w.Header().Set("Content-Type", "application/json")
			w.Header().Set("Cache-Control", "no-store")
			w.WriteHeader(http.StatusUnauthorized)
			_, _ = w.Write([]byte("{\"error\":\"unauthorized\"}\n"))
			return
		}
		next.ServeHTTP(w, r)
	})
}
