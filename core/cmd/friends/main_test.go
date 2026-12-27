package main

import (
	"bytes"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"reflect"
	"sync"
	"testing"
	"time"
)

const createBody = `{"requestId":"c699497a-0686-4031-917f-c6ef88bac221"}`
const french = `{"step":1,"orders":[["par","Move","bur"]]}`
const german = `{"step":1,"orders":[["mun","Move","bur"]]}`

type table struct {
	s       *server
	host    *httptest.Server
	dir     string
	now     time.Time
	a, b, c string
}

func key() string {
	var b [32]byte
	rand.Read(b[:])
	return hex.EncodeToString(b[:])
}

func newTable(t *testing.T) *table {
	x := &table{dir: filepath.Join(t.TempDir(), "rooms"), now: time.Unix(1800000000, 0), a: key(), b: key(), c: key()}
	x.restart(t)
	t.Cleanup(func() { x.host.Close() })
	return x
}

func (x *table) restart(t *testing.T) {
	t.Helper()
	if x.host != nil {
		x.host.Close()
	}
	s, err := openServer(x.dir, 10*time.Second, time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	s.now = func() time.Time { return x.now }
	x.s = s
	x.host = httptest.NewServer(s)
}

func (x *table) request(t *testing.T, token, path, body string, want int) []byte {
	t.Helper()
	method := "GET"
	if body != "" {
		method = "POST"
	}
	req, err := http.NewRequest(method, x.host.URL+"/v1"+path, bytes.NewBufferString(body))
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Content-Type", "application/json")
	res, err := x.host.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	b, err := io.ReadAll(res.Body)
	if err != nil {
		t.Fatal(err)
	}
	if res.StatusCode != want || !json.Valid(b) || res.Header.Get("Cache-Control") != "no-store" {
		t.Errorf("%s got status %d, want %d and uncached JSON", method, res.StatusCode, want)
	}
	if token != "" && len(token) == 64 && bytes.Contains(b, []byte(token)) {
		t.Error("response contains a credential")
	}
	return b
}

func (x *table) snap(t *testing.T, token, path, body string) snapshot {
	t.Helper()
	var v snapshot
	b := x.request(t, token, path, body, 200)
	if !decode(b, &v) || v.ID == "" || v.ID != v.State.GameID || v.State.Human != v.Legal.Nation || v.State.Seed != 0 || v.State.Phase != v.Legal.Phase || v.State.PendingOrders == nil {
		t.Fatal("invalid client snapshot")
	}
	return v
}

func invite(v snapshot) string { return `{"code":"` + v.Code + `"}` }

func (x *table) start(t *testing.T) string {
	t.Helper()
	v := x.snap(t, x.a, "/games", createBody)
	joined := x.snap(t, x.b, "/join", invite(v))
	if joined.ID != v.ID || joined.Status != "running" || joined.Step != 1 || joined.State.Human != "Germany" || joined.Code != "" || joined.Deadline != x.now.Add(10*time.Second).UnixMilli() {
		t.Fatal("bad start")
	}
	return "/games/" + v.ID
}

func TestInviteOnly(t *testing.T) {
	x := newTable(t)
	x.request(t, "", "/games", "", 401)
	x.request(t, x.a, "/games", `{}`, 400)
	v := x.snap(t, x.a, "/games", createBody)
	path := "/games/" + v.ID
	if v.Status != "waiting" || v.Step != 0 || v.Deadline != 0 || v.State.Human != "France" || len(v.Code) != 8 || v.ExpiresAt != x.now.Add(time.Minute).UnixMilli() {
		t.Fatal("bad invitation")
	}
	x.request(t, x.a, "/join", invite(v), 404)
	x.request(t, x.c, path, "", 404)
	x.request(t, v.Code, path, "", 401)
	x.request(t, x.a, path+"/orders", french, 409)
	x.now = x.now.Add(30 * time.Second)
	x.restart(t)
	if again := x.snap(t, x.a, "/games", createBody); again.ID != v.ID || again.Code != v.Code || again.Step != 0 {
		t.Fatal("retry changed invitation")
	}
	x.snap(t, x.b, "/join", invite(v))
	x.request(t, x.c, "/join", invite(v), 404)
	x.request(t, x.c, path, "", 404)
	x.request(t, x.c, path+"/orders", german, 404)
	if b := x.request(t, x.c, "/games", "", 200); string(bytes.TrimSpace(b)) != `{"games":[]}` {
		t.Fatal("outsider saw a room")
	}
	if x.snap(t, x.a, path, "").Code != "" {
		t.Fatal("consumed code visible")
	}
}

func TestInvitationExpiresWithoutStarting(t *testing.T) {
	x := newTable(t)
	v := x.snap(t, x.a, "/games", createBody)
	x.now = x.now.Add(time.Minute)
	x.request(t, x.b, "/join", invite(v), 404)
	expired := x.snap(t, x.a, "/games/"+v.ID, "")
	if expired.Status != "expired" || expired.Code != "" || expired.Step != 0 || expired.Last != nil || expired.Deadline != 0 {
		t.Fatal("expired room started")
	}
}

func TestSecretOrdersRestartAndRetry(t *testing.T) {
	x := newTable(t)
	path := x.start(t)
	orders := path + "/orders"
	x.request(t, x.a, orders, `{"step":1,"orders":[["par","Hold"],["mun","Hold"]]}`, 422)
	x.request(t, x.a, orders, `{"step":1,"orders":[],"nation":"Germany"}`, 400)
	x.request(t, x.a, orders, `{"step":1}`, 400)
	if v := x.snap(t, x.a, path, ""); v.Ready || len(v.State.PendingOrders) > 0 {
		t.Fatal("partial acceptance")
	}
	first := x.snap(t, x.a, orders, french)
	if !first.Ready || first.Step != 1 || len(first.State.PendingOrders["France"]) != 1 {
		t.Fatal("order not held")
	}
	x.request(t, x.a, orders, `{"step":1,"orders":[]}`, 409)
	x.restart(t)
	other := x.snap(t, x.b, path, "")
	if !other.OpponentReady || other.Ready || len(other.State.PendingOrders) != 0 || other.Last != nil {
		t.Fatal("opponent view leaked pending orders")
	}
	var mine struct {
		Games []snapshot `json:"games"`
	}
	if !decode(x.request(t, x.a, "/games", "", 200), &mine) || len(mine.Games) != 1 || !reflect.DeepEqual(mine.Games[0], first) {
		t.Fatal("did not restore my orders")
	}
	if !reflect.DeepEqual(first, x.snap(t, x.a, orders, french)) {
		t.Fatal("retry changed state")
	}
	done := x.snap(t, x.b, orders, german)
	if done.Step != 2 || done.Last == nil || done.Last.Turns != 1 || done.Last.Before == nil || len(done.Last.Before.PendingOrders) != 0 || done.Last.Before.Seed != 0 || len(done.Last.Phases) == 0 {
		t.Fatal("missing or private result data")
	}
	seen := map[string]bool{}
	for _, o := range done.Last.Phases[0].Orders {
		if o.Nation == "France" || o.Nation == "Germany" {
			if o.Order[0] == "par" || o.Order[0] == "mun" {
				if o.Result != "bounce" {
					t.Fatal("expected Burgundy standoff")
				}
			} else if o.Order[1] != "Hold" {
				t.Fatal("bot controlled unassigned human unit")
			}
		}
		seen[o.Nation] = true
	}
	burgundy := false
	for _, clash := range done.Last.Phases[0].Bounces {
		if clash.Province == "bur" {
			burgundy = reflect.DeepEqual(clash.Nations, []string{"France", "Germany"})
		}
	}
	if len(seen) != 7 || !burgundy {
		t.Fatalf("expected seven powers and Burgundy bounce: %v, %v", seen, done.Last.Phases[0].Bounces)
	}
	x.restart(t)
	if !reflect.DeepEqual(done, x.snap(t, x.b, orders, german)) {
		t.Fatal("lost response duplicated the turn")
	}
	if a := x.snap(t, x.a, path, ""); !reflect.DeepEqual(a.Last, done.Last) || !reflect.DeepEqual(a.State.Units, done.State.Units) {
		t.Fatal("clients disagree")
	}
	x.request(t, x.b, orders, `{"step":1,"orders":[]}`, 409)
	x.request(t, x.b, orders, `{"step":3,"orders":[]}`, 409)
}

func TestConcurrentReady(t *testing.T) {
	x := newTable(t)
	path := x.start(t)
	var wg sync.WaitGroup
	for range 3 {
		wg.Go(func() { x.request(t, x.a, path+"/orders", french, 200) })
		wg.Go(func() { x.request(t, x.b, path+"/orders", german, 200) })
	}
	wg.Wait()
	if v := x.snap(t, x.a, path, ""); v.Step != 2 || v.Last.Turns != 1 {
		t.Fatal("concurrent submissions duplicated the turn")
	}
}

func TestFailedWriteDoesNotConfirm(t *testing.T) {
	x := newTable(t)
	path := x.start(t)
	x.snap(t, x.a, path+"/orders", french)
	x.s.dir = filepath.Join(x.dir, "missing")
	x.request(t, x.b, path+"/orders", german, 500)
	if v := x.snap(t, x.b, path, ""); v.Ready || v.Step != 1 || !v.OpponentReady {
		t.Fatal("uncommitted state visible")
	}
	x.restart(t)
	if v := x.snap(t, x.b, path+"/orders", german); v.Step != 2 {
		t.Fatal("failed write broke retry")
	}
	b, err := os.ReadFile(filepath.Join(x.dir, filepath.Base(path)+".json"))
	if err != nil || bytes.Contains(b, []byte(x.a)) || bytes.Contains(b, []byte(x.b)) {
		t.Fatal("snapshot missing or contains raw credentials")
	}
}

func (x *table) raw(token, method, path, body string) (int, []byte, error) {
	req, err := http.NewRequest(method, x.host.URL+"/v1"+path, bytes.NewBufferString(body))
	if err != nil {
		return 0, nil, err
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Content-Type", "application/json")
	res, err := x.host.Client().Do(req)
	if err != nil {
		return 0, nil, err
	}
	defer res.Body.Close()
	b, err := io.ReadAll(res.Body)
	return res.StatusCode, b, err
}

func newRequestID() string {
	var b [16]byte
	rand.Read(b[:])
	return fmt.Sprintf("%x-%x-%x-%x-%x", b[0:4], b[4:6], b[6:8], b[8:10], b[10:16])
}

func createWith(requestID string) string { return `{"requestId":"` + requestID + `"}` }

func TestCancelWaitingReplayAndRestart(t *testing.T) {
	x := newTable(t)
	v := x.snap(t, x.a, "/games", createBody)
	path := "/games/" + v.ID
	b, err := os.ReadFile(filepath.Join(x.dir, v.ID+".json"))
	if err != nil || bytes.Contains(b, []byte(`"Cancelled":true`)) {
		t.Fatal("uncancelled snapshot must omit false Cancelled")
	}
	x.request(t, x.c, path+"/cancel", `{}`, 404)
	x.request(t, x.c, path+"/cancel", `{"bogus":1}`, 404)
	x.request(t, x.a, path+"/cancel", `{"bogus":1}`, 400)
	x.request(t, x.a, path+"/cancel", `[]`, 400)
	x.request(t, x.a, path+"/cancel", "", 404)
	if still := x.snap(t, x.a, path, ""); still.Status != "waiting" || still.Code != v.Code {
		t.Fatal("rejected cancel changed waiting room")
	}
	cancelled := x.snap(t, x.a, path+"/cancel", `{}`)
	if cancelled.ID != v.ID || cancelled.Status != "cancelled" || cancelled.Code != "" || cancelled.ExpiresAt != 0 || cancelled.Step != 0 {
		t.Fatal("bad cancelled snapshot")
	}
	if again := x.snap(t, x.a, path+"/cancel", `{}`); !reflect.DeepEqual(again, cancelled) {
		t.Fatal("cancel replay changed state")
	}
	status, body, err := x.raw(x.a, "POST", path+"/cancel", "")
	if err != nil || status != 200 {
		t.Fatalf("empty-body cancel replay got %d, err %v", status, err)
	}
	var emptyReplay snapshot
	if !decode(body, &emptyReplay) || emptyReplay.Status != "cancelled" || emptyReplay.ID != v.ID {
		t.Fatal("empty-body cancel replay mismatch")
	}
	if direct := x.snap(t, x.a, path, ""); direct.Status != "cancelled" || direct.Code != "" || direct.ExpiresAt != 0 {
		t.Fatal("owner direct GET lost cancelled room")
	}
	x.request(t, x.c, path, "", 404)
	x.request(t, x.c, path+"/cancel", `{}`, 404)
	x.request(t, x.b, "/join", invite(v), 404)
	if b := x.request(t, x.a, "/games", "", 200); string(bytes.TrimSpace(b)) != `{"games":[]}` {
		t.Fatal("cancelled room listed")
	}
	if again := x.snap(t, x.a, "/games", createBody); again.ID != v.ID || again.Status != "cancelled" || again.Code != "" {
		t.Fatal("create replay after cancel created a new room")
	}
	b, err = os.ReadFile(filepath.Join(x.dir, v.ID+".json"))
	if err != nil {
		t.Fatal(err)
	}
	var stored room
	if json.Unmarshal(b, &stored) != nil || !stored.Cancelled || stored.Code != "" || stored.ExpiresAt != 0 || stored.RequestID != "c699497a-0686-4031-917f-c6ef88bac221" {
		t.Fatal("cancelled room not persisted as specified")
	}
	x.restart(t)
	if again := x.snap(t, x.a, path+"/cancel", `{}`); again.Status != "cancelled" || again.ID != v.ID {
		t.Fatal("cancel replay after restart failed")
	}
	if direct := x.snap(t, x.a, path, ""); direct.Status != "cancelled" {
		t.Fatal("cancelled room lost after restart")
	}
	if again := x.snap(t, x.a, "/games", createBody); again.ID != v.ID || again.Status != "cancelled" {
		t.Fatal("create replay after restart changed cancelled room")
	}
	if b := x.request(t, x.a, "/games", "", 200); string(bytes.TrimSpace(b)) != `{"games":[]}` {
		t.Fatal("cancelled room listed after restart")
	}
}

func TestCancelFailedWriteDoesNotConfirm(t *testing.T) {
	x := newTable(t)
	v := x.snap(t, x.a, "/games", createBody)
	path := "/games/" + v.ID
	x.s.dir = filepath.Join(x.dir, "missing")
	x.request(t, x.a, path+"/cancel", `{}`, 500)
	x.s.dir = x.dir
	if still := x.snap(t, x.a, path, ""); still.Status != "waiting" || still.Code != v.Code || still.ExpiresAt != v.ExpiresAt {
		t.Fatal("uncommitted cancel visible")
	}
	if cancelled := x.snap(t, x.a, path+"/cancel", `{}`); cancelled.Status != "cancelled" {
		t.Fatal("cancel retry after failed write failed")
	}
}

func TestCancelExpiredAndStarted(t *testing.T) {
	x := newTable(t)
	v := x.snap(t, x.a, "/games", createBody)
	expiredPath := "/games/" + v.ID
	x.now = x.now.Add(time.Minute)
	if expired := x.snap(t, x.a, expiredPath, ""); expired.Status != "expired" {
		t.Fatal("room did not expire")
	}
	x.request(t, x.b, expiredPath+"/cancel", `{}`, 404)
	if cancelled := x.snap(t, x.a, expiredPath+"/cancel", `{}`); cancelled.Status != "cancelled" || cancelled.Code != "" || cancelled.ExpiresAt != 0 {
		t.Fatal("expired room cannot be cancelled by creator")
	}

	started := x.snap(t, x.a, "/games", createWith(newRequestID()))
	x.snap(t, x.b, "/join", invite(started))
	startPath := "/games/" + started.ID
	x.request(t, x.b, startPath+"/cancel", `{}`, 404)
	x.request(t, x.c, startPath+"/cancel", `{}`, 404)
	x.request(t, x.a, startPath+"/cancel", `{}`, 409)
	if running := x.snap(t, x.a, startPath, ""); running.Status != "running" {
		t.Fatal("rejected cancel changed running room")
	}
}

func TestCancelJoinRace(t *testing.T) {
	x := newTable(t)
	v := x.snap(t, x.a, "/games", createBody)
	path := "/games/" + v.ID
	var wg sync.WaitGroup
	statuses := make([]int, 2)
	wg.Add(2)
	go func() {
		defer wg.Done()
		status, _, err := x.raw(x.b, "POST", "/join", invite(v))
		if err == nil {
			statuses[0] = status
		}
	}()
	go func() {
		defer wg.Done()
		status, _, err := x.raw(x.a, "POST", path+"/cancel", `{}`)
		if err == nil {
			statuses[1] = status
		}
	}()
	wg.Wait()
	joinWon := statuses[0] == 200
	cancelWon := statuses[1] == 200
	if joinWon == cancelWon {
		t.Fatalf("join/cancel race statuses %v, want exactly one winner", statuses)
	}
	if joinWon {
		if statuses[1] != 409 {
			t.Fatalf("losing cancel got %d, want 409", statuses[1])
		}
		if running := x.snap(t, x.a, path, ""); running.Status != "running" {
			t.Fatal("join won but room is not running")
		}
	} else {
		if statuses[0] != 404 {
			t.Fatalf("losing join got %d, want 404", statuses[0])
		}
		if cancelled := x.snap(t, x.a, path, ""); cancelled.Status != "cancelled" {
			t.Fatal("cancel won but room is not cancelled")
		}
	}
}
