package main

import (
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

const (
	transportAccessToken = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
	transportCreateBody  = `{"requestId":"c699497a-0686-4031-917f-c6ef88bac221"}`
	transportFrench      = `{"step":1,"orders":[["par","Move","bur"]]}`
	transportGerman      = `{"step":1,"orders":[["mun","Move","bur"]]}`
)

func writeAccessFile(t *testing.T, content string, perm os.FileMode) string {
	t.Helper()
	path := filepath.Join(t.TempDir(), "access")
	if err := os.WriteFile(path, []byte(content), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(path, perm); err != nil {
		t.Fatal(err)
	}
	return path
}

func transportRequest(t *testing.T, host *httptest.Server, method, path, body, player, group string, want int) []byte {
	t.Helper()
	req, err := http.NewRequest(method, host.URL+"/v1"+path, bytes.NewBufferString(body))
	if err != nil {
		t.Fatal(err)
	}
	if player != "" {
		req.Header.Set("Authorization", "Bearer "+player)
	}
	if group != "" {
		req.Header.Set("X-Waltz-Access", group)
	}
	if body != "" {
		req.Header.Set("Content-Type", "application/json")
	}
	res, err := host.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	b, err := io.ReadAll(res.Body)
	if err != nil {
		t.Fatal(err)
	}
	if res.StatusCode != want || !json.Valid(b) || res.Header.Get("Cache-Control") != "no-store" {
		t.Fatalf("%s %s got status %d, want %d and uncached JSON", method, path, res.StatusCode, want)
	}
	if group != "" && bytes.Contains(b, []byte(group)) {
		t.Fatal("response contains the group access token")
	}
	return b
}

func TestTransportBindAndTLSSettings(t *testing.T) {
	access := writeAccessFile(t, transportAccessToken, 0600)
	tests := []struct {
		name     string
		bind     string
		cert     string
		key      string
		access   string
		wantOK   bool
		wantTLS  bool
		wantAddr string
	}{
		{name: "default loopback", bind: "127.0.0.1", wantOK: true, wantAddr: "127.0.0.1:18765"},
		{name: "IPv6 loopback", bind: "::1", wantOK: true, wantAddr: "[::1]:18765"},
		{name: "loopback TLS", bind: "127.0.0.1", cert: "cert.pem", key: "key.pem", wantOK: false},
		{name: "loopback group access", bind: "127.0.0.1", access: access, wantOK: false},
		{name: "self-host", bind: "192.0.2.10", cert: "cert.pem", key: "key.pem", access: access, wantOK: true, wantTLS: true, wantAddr: "192.0.2.10:18765"},
		{name: "hostname", bind: "localhost", wantOK: false},
		{name: "empty bind", bind: "", wantOK: false},
		{name: "bind includes port", bind: "127.0.0.1:18765", wantOK: false},
		{name: "multiple addresses", bind: "127.0.0.1,192.0.2.10", wantOK: false},
		{name: "whitespace bind", bind: " 127.0.0.1", wantOK: false},
		{name: "non-loopback without TLS", bind: "192.0.2.10", access: access, wantOK: false},
		{name: "non-loopback cert only", bind: "192.0.2.10", cert: "cert.pem", access: access, wantOK: false},
		{name: "non-loopback key only", bind: "192.0.2.10", key: "key.pem", access: access, wantOK: false},
		{name: "non-loopback without access", bind: "192.0.2.10", cert: "cert.pem", key: "key.pem", wantOK: false},
		{name: "wildcard without TLS", bind: "0.0.0.0", access: access, wantOK: false},
		{name: "wildcard without access", bind: "0.0.0.0", cert: "cert.pem", key: "key.pem", wantOK: false},
		{name: "loopback cert only", bind: "127.0.0.1", cert: "cert.pem", wantOK: false},
		{name: "loopback key only", bind: "127.0.0.1", key: "key.pem", wantOK: false},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			got, err := newTransport(transportOptions{bind: tc.bind, port: 18765, certFile: tc.cert, keyFile: tc.key, accessFile: tc.access})
			if !tc.wantOK {
				if err == nil {
					t.Fatalf("accepted bind %q with cert=%q key=%q access=%q", tc.bind, tc.cert, tc.key, tc.access)
				}
				return
			}
			if err != nil {
				t.Fatal(err)
			}
			if got.useTLS != tc.wantTLS || got.listenAddr() != tc.wantAddr {
				t.Fatalf("got TLS=%v addr=%q", got.useTLS, got.listenAddr())
			}
		})
	}
}

func TestAccessFileValidation(t *testing.T) {
	if len(transportAccessToken) != accessLength {
		t.Fatalf("test token has length %d, want %d", len(transportAccessToken), accessLength)
	}
	for _, tc := range []struct {
		name    string
		content string
		perm    os.FileMode
	}{
		{name: "exact line", content: transportAccessToken, perm: 0600},
		{name: "trailing newline", content: transportAccessToken + "\n", perm: 0600},
		{name: "owner read only", content: transportAccessToken, perm: 0400},
	} {
		t.Run("accepted "+tc.name, func(t *testing.T) {
			got, err := loadAccessFile(writeAccessFile(t, tc.content, tc.perm))
			if err != nil {
				t.Fatal(err)
			}
			if string(got[:]) != transportAccessToken {
				t.Fatal("loaded wrong access token")
			}
		})
	}

	for _, tc := range []struct {
		name    string
		content string
		perm    os.FileMode
	}{
		{name: "short", content: transportAccessToken[:63], perm: 0600},
		{name: "long", content: transportAccessToken + "0", perm: 0600},
		{name: "uppercase", content: strings.ToUpper(transportAccessToken), perm: 0600},
		{name: "leading space", content: " " + transportAccessToken, perm: 0600},
		{name: "two newlines", content: transportAccessToken + "\n\n", perm: 0600},
		{name: "CRLF", content: transportAccessToken + "\r\n", perm: 0600},
		{name: "extra line", content: transportAccessToken + "\n" + transportAccessToken, perm: 0600},
		{name: "group readable", content: transportAccessToken, perm: 0640},
		{name: "world readable", content: transportAccessToken, perm: 0604},
		{name: "group writable", content: transportAccessToken, perm: 0620},
	} {
		t.Run("rejected "+tc.name, func(t *testing.T) {
			if _, err := loadAccessFile(writeAccessFile(t, tc.content, tc.perm)); err == nil {
				t.Fatal("accepted invalid access file")
			}
		})
	}

	if _, err := loadAccessFile(filepath.Join(t.TempDir(), "missing")); err == nil {
		t.Fatal("accepted missing access file")
	}
	if _, err := loadAccessFile(t.TempDir()); err == nil {
		t.Fatal("accepted directory as access file")
	}
}

func TestGroupAccessRequired(t *testing.T) {
	access := writeAccessFile(t, transportAccessToken, 0600)
	tr, err := newTransport(transportOptions{bind: "192.0.2.10", port: 18765, certFile: "cert.pem", keyFile: "key.pem", accessFile: access})
	if err != nil {
		t.Fatal(err)
	}
	s, err := openServer(filepath.Join(t.TempDir(), "rooms"), 10*time.Second, time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	s.now = func() time.Time { return time.Unix(1800000000, 0) }
	host := httptest.NewTLSServer(tr.wrap(s))
	defer host.Close()

	playerA := strings.Repeat("1", 64)
	playerB := strings.Repeat("2", 64)
	wrongGroup := strings.Repeat("f", 64)

	for _, tc := range []struct {
		name   string
		player string
		group  string
	}{
		{name: "missing group token", player: playerA},
		{name: "wrong group token", player: playerA, group: wrongGroup},
		{name: "uppercase group token", player: playerA, group: strings.ToUpper(transportAccessToken)},
		{name: "short group token", player: playerA, group: transportAccessToken[:63]},
		{name: "missing player token", group: transportAccessToken},
		{name: "malformed player token", player: "invalid", group: transportAccessToken},
	} {
		t.Run(tc.name, func(t *testing.T) {
			transportRequest(t, host, "POST", "/games", transportCreateBody, tc.player, tc.group, http.StatusUnauthorized)
		})
	}

	createdBody := transportRequest(t, host, "POST", "/games", transportCreateBody, playerA, transportAccessToken, http.StatusOK)
	var created snapshot
	if !decode(createdBody, &created) || created.Status != "waiting" || created.Code == "" {
		t.Fatal("valid group access did not reach the game API")
	}
	joinBody := transportRequest(t, host, "POST", "/join", `{"code":"`+created.Code+`"}`, playerB, transportAccessToken, http.StatusOK)
	var joined snapshot
	if !decode(joinBody, &joined) || joined.ID != created.ID || joined.Status != "running" {
		t.Fatal("second player could not use the game API with group access")
	}

	playerC := strings.Repeat("3", 64)
	path := "/games/" + created.ID
	transportRequest(t, host, "GET", path, "", playerC, transportAccessToken, http.StatusNotFound)
	transportRequest(t, host, "POST", "/join", `{"code":"`+created.Code+`"}`, playerC, transportAccessToken, http.StatusNotFound)
	transportRequest(t, host, "POST", path+"/orders", transportFrench, playerA, transportAccessToken, http.StatusOK)
	transportRequest(t, host, "POST", path+"/orders", transportGerman, playerB, transportAccessToken, http.StatusOK)
	for _, player := range []string{playerA, playerB} {
		body := transportRequest(t, host, "GET", path, "", player, transportAccessToken, http.StatusOK)
		var done snapshot
		if !decode(body, &done) || done.Step != 2 || done.Last == nil {
			t.Fatal("players could not resume the same resolved turn over HTTPS")
		}
	}
}

func TestDefaultLocalModeCompatible(t *testing.T) {
	tr, err := newTransport(transportOptions{bind: "127.0.0.1", port: 18765})
	if err != nil {
		t.Fatal(err)
	}
	if tr.useTLS || tr.listenAddr() != "127.0.0.1:18765" {
		t.Fatalf("unexpected default transport: TLS=%v addr=%q", tr.useTLS, tr.listenAddr())
	}
	s, err := openServer(filepath.Join(t.TempDir(), "rooms"), 10*time.Second, time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	s.now = func() time.Time { return time.Unix(1800000000, 0) }
	host := httptest.NewServer(tr.wrap(s))
	defer host.Close()

	playerA := strings.Repeat("1", 64)
	playerB := strings.Repeat("2", 64)
	createdBody := transportRequest(t, host, "POST", "/games", transportCreateBody, playerA, "", http.StatusOK)
	var created snapshot
	if !decode(createdBody, &created) || created.Status != "waiting" {
		t.Fatal("default local mode failed to create a game")
	}
	joinedBody := transportRequest(t, host, "POST", "/join", `{"code":"`+created.Code+`"}`, playerB, "", http.StatusOK)
	var joined snapshot
	if !decode(joinedBody, &joined) || joined.Status != "running" || joined.Step != 1 {
		t.Fatal("default local mode failed to join a game")
	}
	path := "/games/" + created.ID
	transportRequest(t, host, "POST", path+"/orders", transportFrench, playerA, "", http.StatusOK)
	doneBody := transportRequest(t, host, "POST", path+"/orders", transportGerman, playerB, "", http.StatusOK)
	var done snapshot
	if !decode(doneBody, &done) || done.Step != 2 || done.Last == nil {
		t.Fatal("default local mode did not resolve orders")
	}
}
