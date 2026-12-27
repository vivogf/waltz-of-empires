package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/http/httptest"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
	"time"
)

func newPracticeTable(t *testing.T) *table {
	t.Helper()
	if !playLockSupported {
		t.Skip("Play store locking requires Linux or macOS")
	}
	x := &table{dir: filepath.Join(t.TempDir(), "rooms"), now: time.Now(), a: key(), b: key(), c: key()}
	restartPractice(t, x)
	t.Cleanup(func() {
		x.host.Close()
		x.s.play.close()
	})
	return x
}

func restartPractice(t *testing.T, x *table) {
	t.Helper()
	if x.host != nil {
		x.host.Close()
		if err := x.s.play.close(); err != nil {
			t.Fatal(err)
		}
	}
	moderation, err := openPlayModerationMode(x.dir, x.now, true, true)
	if err != nil {
		t.Fatal(err)
	}
	s, err := openRoomStoreMode(x.dir, time.Hour, time.Hour, true, moderation)
	if err != nil {
		moderation.close()
		t.Fatal(err)
	}
	s.now = func() time.Time { return x.now }
	s.hosted, err = newHostedAccess("any", "", false)
	if err != nil {
		moderation.close()
		t.Fatal(err)
	}
	x.s = s
	x.host = httptest.NewTLSServer(transport{useTLS: true, hosted: true}.wrap(s))
}

func practiceFingerprint(token string) string {
	raw, err := hex.DecodeString(token)
	if err != nil {
		panic("invalid synthetic installation key")
	}
	return fmt.Sprintf("%x", sha256.Sum256(raw))
}

func practiceRequest(id, token string) string {
	return strings.TrimSuffix(hostedCreateInput(id, "classical", "England", 5), "}") +
		`,"inviteOnly":true,"practiceGuest":"` + practiceFingerprint(token) + `"}`
}

func TestPracticeStoreAndServerModesAreSeparate(t *testing.T) {
	if !playLockSupported {
		t.Skip("Play store locking requires Linux or macOS")
	}
	for _, opts := range []struct {
		play, hosted, proxy bool
		create, socket      string
		valid               bool
	}{
		{true, true, true, "any", "/private/qa/friends.sock", true},
		{false, true, true, "any", "/private/qa/friends.sock", false},
		{true, false, true, "any", "/private/qa/friends.sock", false},
		{true, true, false, "any", "/private/qa/friends.sock", false},
		{true, true, true, "allowlist", "/private/qa/friends.sock", false},
		{true, true, true, "any", "", false},
	} {
		if validPracticeOptions(opts.play, opts.hosted, opts.proxy, opts.create, opts.socket) != opts.valid {
			t.Fatal("practice accepted incorrect flags or rejected the supported setup")
		}
	}

	for _, practice := range []bool{false, true} {
		dir, now := filepath.Join(t.TempDir(), "rooms"), time.Now()
		state, err := openPlayModerationMode(dir, now, true, practice)
		if err != nil {
			t.Fatal(err)
		}
		if err := state.close(); err != nil {
			t.Fatal(err)
		}
		if _, err := openPlayModerationMode(dir, now, true, !practice); !errors.Is(err, playPracticeModeMismatch) {
			t.Fatal("the other Play mode opened this store")
		}
		if _, err := openRoomStore(dir, time.Hour, time.Hour, true); !errors.Is(err, playRequiresMode) {
			t.Fatal("ordinary Friends opened a Play store")
		}
	}
	ordinary := newPlayTable(t)
	base := strings.TrimSuffix(hostedCreateInput(newRequestID(), "classical", "England", 5), "}") + `,"inviteOnly":true`
	ordinary.request(t, ordinary.a, "/games", base+`,"practiceGuest":null}`, 400)
	ordinary.request(t, ordinary.a, "/games", practiceRequest(newRequestID(), ordinary.b), 400)
	room := ordinary.snap(t, ordinary.a, "/games", base+"}")
	ordinary.snap(t, ordinary.c, "/join", tableJoinInput(room.Code, "Germany"))
	ordinary.snap(t, ordinary.a, "/games/"+room.ID+"/control", `{"step":0,"action":"host","nation":"Germany"}`)
	ordinary.snap(t, ordinary.c, "/games/"+room.ID+"/start", "{}")
}

func TestPracticeReservesFranceAndKeepsStandardPlayActions(t *testing.T) {
	x := newPracticeTable(t)
	id := newRequestID()
	input := practiceRequest(id, x.b)
	for _, bad := range []string{
		strings.Replace(input, `,"practiceGuest":"`+practiceFingerprint(x.b)+`"`, "", 1),
		practiceRequest(id, x.a),
		strings.Replace(input, practiceFingerprint(x.b), strings.Repeat("F", 64), 1),
		strings.Replace(input, practiceFingerprint(x.b), strings.Repeat("0", 63), 1),
		strings.Replace(input, `"England"`, `"Germany"`, 1),
		strings.Replace(input, `"classical"`, `"classical-fva"`, 1),
		strings.Replace(input, `"phaseMinutes":5`, `"phaseMinutes":1`, 1),
		strings.Replace(input, `"inviteOnly":true`, `"inviteOnly":false`, 1),
	} {
		x.request(t, x.a, "/games", bad, 400)
	}

	host := x.snap(t, x.a, "/games", input)
	if host.ExpiresAt != x.now.Add(practiceTTL).UnixMilli() || !reflect.DeepEqual(host.Available, []string{"France"}) {
		t.Fatal("unexpected practice invitation choices or expiry")
	}
	path := "/games/" + host.ID
	x.request(t, x.a, path+"/start", "{}", 409)
	preview := fmt.Sprintf(`{"code":%q}`, host.Code)
	x.request(t, x.c, "/preview", preview, 404)
	x.request(t, x.b, "/preview", preview, 200)
	x.request(t, x.c, "/join", tableJoinInput(host.Code, "France"), 404)
	x.request(t, x.b, "/join", tableJoinInput(host.Code, "Germany"), 404)
	restartPractice(t, x)
	again := x.snap(t, x.a, "/games", input)
	if again.ID != host.ID || again.ExpiresAt != host.ExpiresAt {
		t.Fatal("retry or restart replaced the practice reservation")
	}
	x.request(t, x.a, "/games", practiceRequest(id, x.c), 409)
	x.request(t, x.a, "/games", practiceRequest(newRequestID(), x.b), 409)

	type result struct {
		status int
		err    error
	}
	concurrent := func(route, body string, players ...string) []result {
		ch := make(chan result, len(players))
		for _, p := range players {
			go func(token string) {
				status, _, err := x.raw(token, "POST", route, body)
				ch <- result{status, err}
			}(p)
		}
		out := make([]result, 0, len(players))
		for range players {
			out = append(out, <-ch)
		}
		return out
	}
	counts := map[int]int{}
	for _, r := range concurrent("/join", tableJoinInput(host.Code, "France"), x.b, x.c, x.b) {
		if r.err != nil {
			t.Fatal("concurrent join request failed")
		}
		counts[r.status]++
	}
	if counts[200] != 2 || counts[404] != 1 {
		t.Fatalf("wrong join admission counts: %v", counts)
	}
	if who := x.snap(t, x.b, path, ""); !reflect.DeepEqual(who.People, []string{"England", "France"}) {
		t.Fatal("join did not preserve the two reserved seats")
	}
	x.request(t, x.a, path+"/control", `{"step":0,"action":"host","nation":"France"}`, 409)
	x.request(t, x.b, path+"/start", "{}", 404)
	start := x.snap(t, x.a, path+"/start", "{}")
	for _, r := range concurrent(path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, start.Step), x.a, x.b) {
		if r.err != nil || r.status != 200 {
			t.Fatalf("concurrent Hold failed, status=%d", r.status)
		}
	}
	if next := x.snap(t, x.a, path, ""); next.Step <= start.Step || len(next.People) != 2 {
		t.Fatal("both holds did not advance the two-seat game")
	}
	x.request(t, x.c, "/join", tableJoinInput(host.Code, "France"), 404)
	x.request(t, x.c, path, "", 404)
	x.request(t, x.c, path+"_0_1/chat", "", 404)
}

func TestPracticeCleanupAtAccessTickAndStartup(t *testing.T) {
	for _, trigger := range []string{"access", "tick", "startup"} {
		t.Run(trigger, func(t *testing.T) {
			x := newPracticeTable(t)
			if trigger == "startup" {
				x.now = x.now.Add(-practiceTTL - time.Minute)
			}
			host := x.snap(t, x.a, "/games", practiceRequest(newRequestID(), x.b))
			path := "/games/" + host.ID
			x.snap(t, x.b, "/join", tableJoinInput(host.Code, "France"))
			start := x.snap(t, x.a, path+"/start", "{}")
			chat := path + "_0_1/chat"
			x.request(t, x.a, chat+"/key", testChatKeyA, 200)
			x.request(t, x.b, chat+"/key", testChatKeyB, 200)
			x.request(t, x.a, chat+"/accept", `{"version":1}`, 200)
			x.request(t, x.a, chat, chatSend(1, testChatBody), 200)
			x.request(t, x.b, chat+"/report", `{"seq":1,"text":"synthetic practice report"}`, 200)
			control := fmt.Sprintf(`{"step":%d,"action":"pause"}`, start.Step)
			x.snap(t, x.a, path+"/control", control)
			if v := x.snap(t, x.b, path+"/control", control); v.Table.Paused != "vote" {
				t.Fatal("fixture did not pause the running game")
			}
			rooms := filepath.Join(x.dir, host.ID+".json")
			chatFile := filepath.Join(x.dir, "chat", host.ID+"_0_1.json")
			unrelated := filepath.Join(x.dir, "chat", "keep")
			if err := os.WriteFile(unrelated, []byte("synthetic fixture marker"), 0600); err != nil {
				t.Fatal(err)
			}
			x.now = x.now.Add(practiceTTL - time.Millisecond)
			x.request(t, x.b, chat, "", 200)
			x.now = x.now.Add(time.Millisecond)
			switch trigger {
			case "access":
				x.request(t, x.b, chat, "", 404)
			case "tick":
				if err := x.s.tick(); err != nil {
					t.Fatal(err)
				}
			case "startup":
				restartPractice(t, x)
			}
			for _, deleted := range []string{rooms, chatFile} {
				if _, err := os.Stat(deleted); !os.IsNotExist(err) {
					t.Fatal("expired practice file survived cleanup")
				}
			}
			if _, err := os.Stat(unrelated); err != nil {
				t.Fatal("cleanup removed an unrelated file")
			}
			var reportState playState
			reportBytes, err := os.ReadFile(filepath.Join(x.dir, playDirectory, "state.json"))
			if err != nil || json.Unmarshal(reportBytes, &reportState) != nil || len(reportState.Reports) != 1 {
				t.Fatal("practice cleanup removed the moderation report")
			}
			x.request(t, x.a, path, "", 404)
			x.request(t, x.b, chat, "", 404)
			x.snap(t, x.a, "/games", practiceRequest(newRequestID(), x.b))
		})
	}
}

func TestPracticeCleanupRetriesAndNeverFollowsChatSymlink(t *testing.T) {
	x := newPracticeTable(t)
	host := x.snap(t, x.a, "/games", practiceRequest(newRequestID(), x.b))
	chatDir := filepath.Join(x.dir, "chat")
	if err := os.Mkdir(chatDir, 0700); err != nil {
		t.Fatal(err)
	}
	target := filepath.Join(t.TempDir(), "synthetic-keep")
	if err := os.WriteFile(target, []byte("keep"), 0600); err != nil {
		t.Fatal(err)
	}
	link := filepath.Join(chatDir, host.ID+"_0_1.json")
	if err := os.Symlink(target, link); err != nil {
		t.Fatal(err)
	}
	x.now = x.now.Add(practiceTTL)
	x.request(t, x.a, "/games/"+host.ID, "", 404)
	if err := x.s.tick(); err == nil {
		t.Fatal("unsafe cleanup did not report the disk error")
	}
	if _, err := os.Stat(filepath.Join(x.dir, host.ID+".json")); err != nil {
		t.Fatal("cleanup forgot the room before deleting its chat")
	}
	if raw, err := os.ReadFile(target); err != nil || string(raw) != "keep" {
		t.Fatal("cleanup affected the symlink target")
	}
	if err := os.Remove(link); err != nil {
		t.Fatal(err)
	}
	x.request(t, x.a, "/games/"+host.ID, "", 404)
}

func TestPracticeRetainsHostedRoomCapacity(t *testing.T) {
	x := newPracticeTable(t)
	for i := 1; i <= hostedOpenRoomLimit+1; i++ {
		req := httptest.NewRequest("POST", "/v1/games", strings.NewReader(practiceRequest(newRequestID(), key())))
		req.RemoteAddr = fmt.Sprintf("192.0.2.%d:1234", i)
		req.Header.Set("Authorization", "Bearer "+key())
		result := httptest.NewRecorder()
		x.s.ServeHTTP(result, req)
		if i <= hostedOpenRoomLimit {
			if result.Code != 200 {
				t.Fatalf("practice room %d was rejected: status=%d", i, result.Code)
			}
		} else if result.Code != 409 || !strings.Contains(result.Body.String(), roomLimit.code) {
			t.Fatal("practice did not preserve hosted room capacity")
		}
	}
}

func TestPracticeCleanupFailureDoesNotInterruptAnotherRoom(t *testing.T) {
	x := newPracticeTable(t)
	expiring := x.snap(t, x.a, "/games", practiceRequest(newRequestID(), x.b))
	oldPath := "/games/" + expiring.ID
	oldChat := oldPath + "_0_1/chat"
	x.snap(t, x.b, "/join", tableJoinInput(expiring.Code, "France"))
	x.snap(t, x.a, oldPath+"/start", "{}")

	x.now = x.now.Add(practiceTTL - time.Minute)
	guest := key()
	input := practiceRequest(newRequestID(), guest)
	current := x.snap(t, x.c, "/games", input)
	path := "/games/" + current.ID
	chat := path + "_0_1/chat"
	x.snap(t, guest, "/join", tableJoinInput(current.Code, "France"))
	running := x.snap(t, x.c, path+"/start", "{}")
	x.request(t, x.c, chat+"/key", testChatKeyA, 200)
	x.request(t, guest, chat+"/key", testChatKeyB, 200)
	x.request(t, x.c, chat+"/accept", `{"version":1}`, 200)

	obstacle := filepath.Join(x.dir, "chat", expiring.ID+"_0_1.json")
	if err := os.WriteFile(obstacle, []byte("synthetic unsafe file"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(obstacle, 0640); err != nil {
		t.Fatal(err)
	}
	x.now = x.now.Add(time.Minute)

	x.request(t, x.a, oldPath, "", 404)
	x.request(t, x.b, oldChat, "", 404)
	x.request(t, x.a, oldChat+"/key", testChatKeyA, 404)
	x.request(t, x.c, path, "", 200)
	x.request(t, x.c, "/games", input, 200)
	x.request(t, guest, chat, "", 200)
	x.request(t, x.c, chat, chatSend(1, testChatBody), 200)
	hold := fmt.Sprintf(`{"step":%d,"orders":[]}`, running.Step)
	x.request(t, x.c, path+"/orders", hold, 200)
	x.request(t, key(), "/games", practiceRequest(newRequestID(), key()), 500)

	if raw, err := os.ReadFile(obstacle); err != nil || string(raw) != "synthetic unsafe file" {
		t.Fatal("cleanup touched a file without private permissions")
	}
	if err := os.Remove(obstacle); err != nil {
		t.Fatal(err)
	}
	x.request(t, x.a, oldPath, "", 404)
	if _, err := os.Stat(filepath.Join(x.dir, expiring.ID+".json")); !os.IsNotExist(err) {
		t.Fatal("expired room survived after removing the obstacle")
	}
}
