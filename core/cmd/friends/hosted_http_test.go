package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestHostedProxyAndRoomFlow(t *testing.T) {
	owner, guest, stranger := key(), key(), key()
	raw, _ := hex.DecodeString(owner)
	hash := sha256.Sum256(raw)
	owners := hostedTestWriteOwners(t, hex.EncodeToString(hash[:])+"\n", 0600)
	s, err := openRoomStore(filepath.Join(t.TempDir(), "rooms"), time.Hour, time.Hour, true)
	if err != nil {
		t.Fatal(err)
	}
	s.hosted, err = newHostedAccess("allowlist", owners, true)
	if err != nil {
		t.Fatal(err)
	}
	tr, err := newTransport(transportOptions{bind: "127.0.0.1", port: 18766, proxy: true, hosted: true})
	if err != nil {
		t.Fatal(err)
	}
	host := httptest.NewServer(withLocalHealth(tr.wrap(s)))
	defer host.Close()
	request := func(method, path, claim, body, forwarded string, want int) []byte {
		t.Helper()
		req, err := http.NewRequest(method, host.URL+path, strings.NewReader(body))
		if err != nil {
			t.Fatal(err)
		}
		req.Header.Set("Authorization", "Bearer "+claim)
		if forwarded != "" {
			req.Header.Set("X-Forwarded-Proto", forwarded)
			req.Header.Set("X-Waltz-Client-IP", "192.0.2.10")
		}
		resp, err := host.Client().Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer resp.Body.Close()
		result, err := io.ReadAll(resp.Body)
		if err != nil || resp.StatusCode != want || resp.Header.Get("Cache-Control") != "no-store" {
			t.Fatalf("%s %s status=%d cache=%q err=%v", method, path, resp.StatusCode, resp.Header.Get("Cache-Control"), err)
		}
		return result
	}
	snap := func(method, path, claim, body string) snapshot {
		t.Helper()
		var v snapshot
		if err := json.Unmarshal(request(method, path, claim, body, "https", 200), &v); err != nil {
			t.Fatal(err)
		}
		return v
	}

	if body := request("GET", "/healthz", "", "", "", 204); len(body) != 0 {
		t.Fatal("health returned details")
	}
	request("GET", "/healthz", "", "", "https", 404)
	request("POST", "/v1/games", owner, createBody, "", 401)
	request("GET", "/v1/games", owner, "", "http", 401)
	if got := string(request("GET", "/v1/games", guest, "", "https", 200)); strings.TrimSpace(got) != `{"canChat":true,"canCreate":false,"canExpand":true,"canInvite":true,"games":[]}` {
		t.Fatal("guest list leaked information")
	}
	if got := string(request("GET", "/v1/games", owner, "", "https", 200)); strings.TrimSpace(got) != `{"canChat":true,"canCreate":true,"canExpand":true,"canInvite":true,"games":[]}` {
		t.Fatal("owner capability is absent")
	}
	request("POST", "/v1/games", guest, createBody, "https", 403)
	room := snap("POST", "/v1/games", owner, createBody)
	path := "/v1/games/" + room.ID
	request("GET", path, stranger, "", "https", 404)
	joined := snap("POST", "/v1/join", guest, invite(room))
	if joined.ID != room.ID || joined.Step != 1 || joined.Code != "" || joined.State.Human != "Germany" {
		t.Fatal("guest could not join privately by code")
	}
	request("POST", "/v1/join", stranger, invite(room), "https", 404)
	request("POST", path+"/cancel", owner, "{}", "https", 409)

	room = snap("POST", "/v1/games", owner, createWith(newRequestID()))
	path = "/v1/games/" + room.ID
	cancelled := snap("POST", path+"/cancel", owner, "{}")
	if cancelled.Status != "cancelled" || cancelled.Code != "" {
		t.Fatal("cancel did not revoke code")
	}
	request("POST", "/v1/join", stranger, invite(room), "https", 404)

	spam := key()
	for range 8 {
		request("POST", "/v1/join", spam, `{"code":"AAAAAAAA"}`, "https", 404)
	}
	request("POST", "/v1/join", spam, `{"code":"AAAAAAAA"}`, "https", 429)
}

func TestProxyTransportRejectsUnsafeModes(t *testing.T) {
	path := writeAccessFile(t, transportAccessToken, 0600)
	for _, invalid := range []transportOptions{
		{bind: "0.0.0.0", port: 18766, proxy: true, hosted: true},
		{bind: "127.0.0.1", port: 18766, hosted: true},
		{bind: "127.0.0.1", port: 18766, proxy: true},
		{bind: "127.0.0.1", port: 18766, proxy: true, hosted: true, accessFile: path},
		{bind: "127.0.0.1", port: 18766, proxy: true, hosted: true, certFile: "public.pem", keyFile: "private.pem"},
	} {
		if _, err := newTransport(invalid); err == nil {
			t.Fatal("accepted an unsafe proxy mode")
		}
	}
	cfg, err := newTransport(transportOptions{bind: "127.0.0.1", port: 18766, proxy: true, accessFile: path})
	if err != nil {
		t.Fatal(err)
	}
	r := httptest.NewRequest("GET", "/v1/games", nil)
	r.RemoteAddr = "127.0.0.1:43210"
	r.Header.Add("X-Forwarded-Proto", "https")
	r.Header.Add("X-Forwarded-Proto", "https")
	r.Header.Set(accessHeader, transportAccessToken)
	rec := httptest.NewRecorder()
	cfg.wrap(http.HandlerFunc(func(http.ResponseWriter, *http.Request) { t.Fatal("accepted ambiguous forwarded protocol") })).ServeHTTP(rec, r)
	if rec.Code != 401 || rec.Header().Get("Cache-Control") != "no-store" {
		t.Fatalf("expected denied proxy request, got %d", rec.Code)
	}
}

func TestHostedRateLimitPrecedesDeadlineWrites(t *testing.T) {
	s, err := openRoomStore(filepath.Join(t.TempDir(), "rooms"), time.Minute, time.Hour, true)
	if err != nil {
		t.Fatal(err)
	}
	s.hosted, err = newHostedAccess("any", "", false)
	if err != nil {
		t.Fatal(err)
	}
	claim := key()
	raw, _ := hex.DecodeString(claim)
	seat := sha256.Sum256(raw)
	code, err := s.create(seat, "c699497a-0686-4031-917f-c6ef88bac221", time.Now().Add(-time.Hour).UnixMilli(), nil)
	if err != nil {
		t.Fatal(err)
	}
	v, err := s.join(fingerprint{3}, code.Code, time.Now().Add(-time.Hour).UnixMilli(), "", false)
	if err != nil {
		t.Fatal(err)
	}
	now := time.Now()
	s.now = func() time.Time { return now }
	deadline := s.rooms[v.ID].Deadline
	probe := httptest.NewRequest("GET", "/v1/games/"+v.ID, nil)
	probe.Header.Set("Authorization", "Bearer "+claim)
	for range 90 {
		if err := s.hosted.admitRoom(probe, seat, now); err != nil {
			t.Fatal(err)
		}
	}
	s.dir = filepath.Join(t.TempDir(), "missing")
	rec := httptest.NewRecorder()
	s.ServeHTTP(rec, probe)
	if rec.Code != http.StatusTooManyRequests || s.rooms[v.ID].Deadline != deadline {
		t.Fatalf("request reached overdue room, status=%d", rec.Code)
	}
	probe.RemoteAddr = "192.0.2.99:4242"
	next := now.Add(time.Minute)
	s.now = func() time.Time { return next }
	rec = httptest.NewRecorder()
	s.ServeHTTP(rec, probe)
	if rec.Code != http.StatusInternalServerError {
		t.Fatalf("test could not observe failing deadline write, status=%d", rec.Code)
	}
}

func TestHostedWaitingRoomLimit(t *testing.T) {
	s, err := openRoomStore(filepath.Join(t.TempDir(), "rooms"), time.Hour, time.Hour, true)
	if err != nil {
		t.Fatal(err)
	}
	now := time.Unix(1_700_000_000, 0)
	s.now = func() time.Time { return now }
	s.hosted, err = newHostedAccess("any", "", false)
	if err != nil {
		t.Fatal(err)
	}
	owner, guest := key(), key()
	rawOwner, _ := hex.DecodeString(owner)
	ownerFP := sha256.Sum256(rawOwner)

	post := func(claim, path, body string) *httptest.ResponseRecorder {
		t.Helper()
		req := httptest.NewRequest("POST", path, strings.NewReader(body))
		req.RemoteAddr = "192.0.2.10:4242"
		req.Header.Set("Authorization", "Bearer "+claim)
		rec := httptest.NewRecorder()
		s.ServeHTTP(rec, req)
		return rec
	}
	mustSnap := func(claim, path, body string) snapshot {
		t.Helper()
		rec := post(claim, path, body)
		if rec.Code != http.StatusOK {
			t.Fatalf("POST %s status=%d body=%s", path, rec.Code, strings.TrimSpace(rec.Body.String()))
		}
		var v snapshot
		if err := json.Unmarshal(rec.Body.Bytes(), &v); err != nil {
			t.Fatal(err)
		}
		return v
	}

	req1, req2 := newRequestID(), newRequestID()
	r1 := mustSnap(owner, "/v1/games", createWith(req1))
	r2 := mustSnap(owner, "/v1/games", createWith(req2))

	// Third waiting room returns waiting_room_limit and does not consume admitCreate quota.
	blocked := post(owner, "/v1/games", createWith(newRequestID()))
	if blocked.Code != http.StatusTooManyRequests || strings.TrimSpace(blocked.Body.String()) != `{"error":"waiting_room_limit"}` {
		t.Fatalf("expected waiting_room_limit, got status=%d body=%q", blocked.Code, strings.TrimSpace(blocked.Body.String()))
	}
	if got := blocked.Header().Get("Retry-After"); got != "" {
		t.Fatalf("waiting_room_limit should not send Retry-After, got %q", got)
	}
	if got := s.hosted.createWindow.byPlayer[ownerFP]; got != 2 {
		t.Fatalf("waiting_room_limit consumed create quota: got %d, want 2", got)
	}

	// Retry of an existing waiting room with the same requestId still returns 200.
	retry := mustSnap(owner, "/v1/games", createWith(req2))
	if retry.ID != r2.ID {
		t.Fatalf("retry returned room %s, want %s", retry.ID, r2.ID)
	}

	// Same requestId with different options still returns create_conflict.
	diff := post(owner, "/v1/games", `{"requestId":"`+req2+`","variant":"classical","nation":"France","phaseMinutes":5}`)
	if diff.Code != http.StatusConflict || strings.TrimSpace(diff.Body.String()) != `{"error":"create_conflict"}` {
		t.Fatalf("expected create_conflict, got status=%d body=%q", diff.Code, strings.TrimSpace(diff.Body.String()))
	}

	// Start r2 so it is running, create r3 (2 waiting again), and verify retry of active r2 still works.
	mustSnap(guest, "/v1/join", invite(r2))
	r3 := mustSnap(owner, "/v1/games", createWith(newRequestID()))
	retryActive := mustSnap(owner, "/v1/games", createWith(req2))
	if retryActive.ID != r2.ID || retryActive.Status != "running" {
		t.Fatalf("retry of active room failed: id=%s status=%s", retryActive.ID, retryActive.Status)
	}

	// Cancelling one waiting room allows a fourth creation (4th create in hour).
	mustSnap(owner, "/v1/games/"+r1.ID+"/cancel", "{}")
	r4 := mustSnap(owner, "/v1/games", createWith(newRequestID()))
	mustSnap(owner, "/v1/games/"+r3.ID+"/cancel", "{}")
	mustSnap(owner, "/v1/games/"+r4.ID+"/cancel", "{}")

	// Genuine hourly create rate limit still returns rate_limited.
	limited := post(owner, "/v1/games", createWith(newRequestID()))
	if limited.Code != http.StatusTooManyRequests || strings.TrimSpace(limited.Body.String()) != `{"error":"rate_limited"}` {
		t.Fatalf("expected rate_limited, got status=%d body=%q", limited.Code, strings.TrimSpace(limited.Body.String()))
	}

	t.Run("expired unswept room does not block create", func(t *testing.T) {
		owner2 := key()
		mustSnap(owner2, "/v1/games", createWith(newRequestID()))
		now = now.Add(30 * time.Minute)
		mustSnap(owner2, "/v1/games", createWith(newRequestID()))
		now = now.Add(31 * time.Minute)
		mustSnap(owner2, "/v1/games", createWith(newRequestID()))
	})

	t.Run("concurrent creates at one waiting room", func(t *testing.T) {
		owner3 := key()
		mustSnap(owner3, "/v1/games", createWith(newRequestID()))
		ids := []string{newRequestID(), newRequestID()}
		results := make([]*httptest.ResponseRecorder, 2)
		var wg sync.WaitGroup
		start := make(chan struct{})
		for i, id := range ids {
			wg.Add(1)
			go func(idx int, rid string) {
				defer wg.Done()
				<-start
				results[idx] = post(owner3, "/v1/games", createWith(rid))
			}(i, id)
		}
		close(start)
		wg.Wait()
		okCount, waitLimitCount := 0, 0
		for _, rec := range results {
			switch {
			case rec.Code == http.StatusOK:
				okCount++
			case rec.Code == http.StatusTooManyRequests && strings.TrimSpace(rec.Body.String()) == `{"error":"waiting_room_limit"}`:
				waitLimitCount++
			default:
				t.Fatalf("unexpected concurrent response: status=%d body=%q", rec.Code, strings.TrimSpace(rec.Body.String()))
			}
		}
		if okCount != 1 || waitLimitCount != 1 {
			t.Fatalf("got ok=%d waiting_room_limit=%d, want 1 and 1", okCount, waitLimitCount)
		}
	})
}
