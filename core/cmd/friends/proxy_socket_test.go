//go:build linux || darwin

package main

import (
	"context"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func psTestTransport(t *testing.T, path string) transport {
	t.Helper()
	tr, err := newTransport(transportOptions{proxy: true, hosted: true, proxySocket: path})
	if err != nil {
		t.Fatal(err)
	}
	return tr
}

func psTestClient(t *testing.T, tr transport, path string) *http.Client {
	t.Helper()
	ln, err := listenProxySocket(path)
	if err != nil {
		t.Fatal(err)
	}
	handler := withLocalHealth(tr.wrap(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	})))
	srv := &http.Server{Handler: handler}
	go func() { _ = srv.Serve(ln) }()
	t.Cleanup(func() { _ = srv.Close() })
	return &http.Client{Transport: &http.Transport{DialContext: func(ctx context.Context, _, _ string) (net.Conn, error) {
		var d net.Dialer
		return d.DialContext(ctx, "unix", path)
	}}, Timeout: 2 * time.Second}
}

func psTestRequest(path string, withLocal bool) *http.Request {
	req := httptest.NewRequest(http.MethodGet, "http://proxy/", nil)
	req.RemoteAddr = "203.0.113.9:1234"
	if withLocal {
		req = req.WithContext(context.WithValue(req.Context(), http.LocalAddrContextKey,
			&net.UnixAddr{Name: path, Net: "unix"}))
	}
	return req
}

func TestProxySocketRealServing(t *testing.T) {
	path := filepath.Join(proxyTemp(t), "p.sock")
	tr := psTestTransport(t, path)
	client := psTestClient(t, tr, path)
	info, err := os.Lstat(path)
	if err != nil || info.Mode()&os.ModeSocket == 0 || info.Mode().Perm() != 0o600 {
		t.Fatalf("socket info = %v, %v", info, err)
	}
	req, _ := http.NewRequest(http.MethodGet, "http://proxy/", nil)
	req.Header.Set("X-Forwarded-Proto", "https")
	resp, err := client.Do(req)
	if err != nil || resp.StatusCode != http.StatusOK {
		t.Fatalf("https via socket = %v, %v", resp, err)
	}
	resp.Body.Close()
	resp, err = client.Get("http://proxy/")
	if err != nil || resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("no proto via socket = %v, %v", resp, err)
	}
	resp.Body.Close()
	resp, err = client.Get("http://proxy/healthz")
	if err != nil || resp.StatusCode != http.StatusNoContent {
		t.Fatalf("health via socket = %v, %v", resp, err)
	}
	resp.Body.Close()
}

func TestProxySocketTrustUsesLocalAddr(t *testing.T) {
	path := filepath.Join(proxyTemp(t), "p.sock")
	tr := psTestTransport(t, path)
	req := psTestRequest(path, true)
	req.Header.Set("X-Forwarded-Proto", "https")
	if !tr.secureRequest(req) {
		t.Fatal("real LocalAddr Unix socket should be trusted")
	}
	wrong := psTestRequest(path, false).WithContext(context.WithValue(context.Background(), http.LocalAddrContextKey,
		&net.UnixAddr{Name: "/elsewhere.sock", Net: "unix"}))
	wrong.Header.Set("X-Forwarded-Proto", "https")
	loopbackOnly := psTestRequest(path, false)
	loopbackOnly.RemoteAddr = "127.0.0.1:1234"
	loopbackOnly.Header.Set("X-Forwarded-Proto", "https")
	for name, r := range map[string]*http.Request{"missing local": psTestRequest(path, false), "wrong socket": wrong, "loopback remote only": loopbackOnly} {
		r.Header.Set("X-Forwarded-Proto", "https")
		if tr.secureRequest(r) {
			t.Fatalf("%s: forwarded proto must not be trusted", name)
		}
	}
	// Plain TCP behind-proxy behaviour is unchanged.
	tcp := transport{proxy: true}
	r := httptest.NewRequest(http.MethodGet, "http://proxy/", nil)
	r.RemoteAddr = "127.0.0.1:1234"
	r.Header.Set("X-Forwarded-Proto", "https")
	if !tcp.secureRequest(r) {
		t.Fatal("loopback TCP proxy trust changed")
	}
	// Hosted client IP is trusted only over the real socket.
	hosted := &hostedAccess{behindProxy: true, proxySocket: path}
	r = psTestRequest(path, true)
	r.Header.Set("X-Waltz-Client-IP", "203.0.113.7")
	if _, err := hosted.clientAddr(r); err != nil {
		t.Fatal("client IP over socket rejected")
	}
	r = psTestRequest(path, false)
	r.Header.Set("X-Waltz-Client-IP", "203.0.113.7")
	if _, err := hosted.clientAddr(r); err == nil {
		t.Fatal("client IP without socket accepted")
	}
}

func TestProxySocketConfigRejectsConflicts(t *testing.T) {
	path := filepath.Join(proxyTemp(t), "p.sock")
	cases := []transportOptions{
		{proxySocket: path},
		{proxy: true, proxySocket: path},
		{hosted: true, proxySocket: path},
		{proxy: true, hosted: true, proxySocket: "relative.sock"},
		{proxy: true, hosted: true, proxySocket: "@abstract"},
		{proxy: true, hosted: true, proxySocket: path, accessFile: "/tmp/access"},
		{proxy: true, hosted: true, proxySocket: path, certFile: "/tmp/cert"},
		{proxy: true, hosted: true, proxySocket: path, bindSet: true, bind: "127.0.0.1"},
		{proxy: true, hosted: true, proxySocket: path, portSet: true, port: 18765},
	}
	for i, o := range cases {
		if _, err := newTransport(o); err == nil {
			t.Fatalf("case %d accepted", i)
		}
	}
}

func TestProxySocketPreservesExisting(t *testing.T) {
	dir := proxyTemp(t)
	regular := filepath.Join(dir, "regular.sock")
	if err := os.WriteFile(regular, []byte("keep"), 0o600); err != nil {
		t.Fatal(err)
	}
	if _, err := listenProxySocket(regular); err == nil {
		t.Fatal("regular file accepted")
	}
	if data, _ := os.ReadFile(regular); string(data) != "keep" {
		t.Fatal("regular file not preserved")
	}
	target := filepath.Join(dir, "target")
	if err := os.WriteFile(target, []byte("keep"), 0o600); err != nil {
		t.Fatal(err)
	}
	link := filepath.Join(dir, "link.sock")
	if err := os.Symlink(target, link); err != nil {
		t.Fatal(err)
	}
	if _, err := listenProxySocket(link); err == nil {
		t.Fatal("symlink accepted")
	}
	if data, _ := os.ReadFile(target); string(data) != "keep" {
		t.Fatal("symlink target not preserved")
	}
	realDir := filepath.Join(dir, "real")
	if err := os.Mkdir(realDir, 0o700); err != nil {
		t.Fatal(err)
	}
	dirLink := filepath.Join(dir, "dirlink")
	if err := os.Symlink(realDir, dirLink); err != nil {
		t.Fatal(err)
	}
	if _, err := listenProxySocket(filepath.Join(dirLink, "p.sock")); err == nil {
		t.Fatal("symlinked parent accepted")
	}
}

func TestProxySocketRejectsInsecureParent(t *testing.T) {
	dir := filepath.Join(proxyTemp(t), "shared")
	if err := os.Mkdir(dir, 0o777); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(dir, 0755); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = os.Chmod(dir, 0o700) })
	if _, err := listenProxySocket(filepath.Join(dir, "p.sock")); err == nil {
		t.Fatal("other-accessible parent accepted")
	}
	if _, err := os.Lstat(filepath.Join(dir, "p.sock")); !os.IsNotExist(err) {
		t.Fatal("socket created in insecure parent")
	}
}

func TestProxySocketLiveAndStale(t *testing.T) {
	path := filepath.Join(proxyTemp(t), "p.sock")
	first, err := listenProxySocket(path)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = first.Close() })
	if _, err := listenProxySocket(path); err == nil {
		t.Fatal("live socket replaced")
	}
	// Simulate a crash: the socket file remains but nobody listens.
	unix := first.(*net.UnixListener)
	unix.SetUnlinkOnClose(false)
	if err := unix.Close(); err != nil {
		t.Fatal(err)
	}
	second, err := listenProxySocket(path)
	if err != nil {
		t.Fatalf("stale socket not recovered: %v", err)
	}
	defer func() { _ = second.Close() }()
}

// The system temp path plus a test name can exceed the Unix address limit.
func proxyTemp(t *testing.T) string {
	t.Helper()
	dir, err := os.MkdirTemp("/tmp", "waltz-socket-")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if err := os.RemoveAll(dir); err != nil {
			t.Error(err)
		}
	})
	return dir
}
