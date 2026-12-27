package main

import (
	"bytes"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func newPlayTable(t *testing.T) *table {
	t.Helper()
	if !playLockSupported {
		t.Skip("Play store locking requires Linux or macOS")
	}
	x := newHostedTable(t)
	restartPlay(t, x)
	t.Cleanup(func() {
		x.host.Close()
		x.s.play.close()
	})
	return x
}

func restartPlay(t *testing.T, x *table) {
	t.Helper()
	x.host.Close()
	if x.s.play != nil {
		if err := x.s.play.close(); err != nil {
			t.Fatal(err)
		}
	}
	moderation, err := openPlayModeration(x.dir, x.now, true)
	if err != nil {
		t.Fatal(err)
	}
	x.s, err = openRoomStoreMode(x.dir, time.Hour, time.Hour, true, moderation)
	if err != nil {
		t.Fatal(err)
	}
	x.s.now = func() time.Time { return x.now }
	enableHosted(t, x)
}

func TestPlayHostedInvitations(t *testing.T) {
	x := newPlayTable(t)
	x.request(t, x.a, "/games", createWith(newRequestID()), 400)
	legacy := hostedCreateInput(newRequestID(), "classical", "France", 5)
	x.request(t, x.a, "/games", legacy, 400)
	list := fetchChat[map[string]any](t, x, x.a, "/games", "", 200)
	if list["canModerate"] != true || list["chatRulesVersion"] != float64(1) || list["chatRulesAccepted"] != false {
		t.Fatal("Play capabilities missing")
	}
	room := x.snap(t, x.a, "/games", strings.TrimSuffix(legacy, "}")+`,"inviteOnly":true}`)
	x.request(t, x.b, "/join", hostedJoinInput(room.Code, "Germany"), 404)
	x.snap(t, x.b, "/join", tableJoinInput(room.Code, "Germany"))
	path := "/games/" + room.ID
	x.snap(t, x.a, path+"/start", "{}")
	x.request(t, x.c, "/join", tableJoinInput(room.Code, "Italy"), 404)
	x.request(t, x.c, path, "", 404)
	ordinary := newHostedTable(t)
	list = fetchChat[map[string]any](t, ordinary, ordinary.a, "/games", "", 200)
	if _, ok := list["canModerate"]; ok {
		t.Fatal("ordinary hosted server advertised Play moderation")
	}
	ordinary.snap(t, ordinary.a, "/games", createWith(newRequestID()))
	if _, err := openPlayModeration(ordinary.dir, ordinary.now, true); !errors.Is(err, playLegacyStore) {
		t.Fatal("Play accepted an unmarked hosted store")
	}
	if _, err := openRoomStore(x.dir, time.Hour, time.Hour, true); !errors.Is(err, playRequiresMode) {
		t.Fatal("ordinary hosted server accepted a Play store")
	}
}

func TestPlayStoreOneWriter(t *testing.T) {
	x := newPlayTable(t)
	if _, err := openPlayModeration(x.dir, x.now, false); !errors.Is(err, playStoreInUse) {
		t.Fatal("a second process could open the active moderation store for writing")
	}
	restartPlay(t, x)
}

func TestPlayChatAcceptAndReport(t *testing.T) {
	x := newPlayTable(t)
	create := hostedCreateInput(newRequestID(), "classical", "France", 5)
	room := x.snap(t, x.a, "/games", strings.TrimSuffix(create, "}")+`,"inviteOnly":true}`)
	path := "/games/" + room.ID
	chat := path + "_0_1/chat"
	x.request(t, x.a, chat+"/report", `{"seq":0}`, 404)
	x.snap(t, x.b, "/join", tableJoinInput(room.Code, "Germany"))
	x.request(t, x.c, chat+"/report", `{"seq":0}`, 404)
	x.request(t, "", chat+"/report", `{"seq":0}`, 401)
	x.request(t, x.b, chat+"/report", `{"seq":0}`, 200)
	x.snap(t, x.a, path+"/start", "{}")
	x.request(t, x.a, chat+"/key", testChatKeyA, 200)
	x.request(t, x.b, chat+"/key", testChatKeyB, 200)
	code := fetchChat[map[string]string](t, x, x.a, chat, chatSend(1, testChatBody), 403)
	if code["error"] != "chat_rules_required" {
		t.Fatal("wrong chat consent error")
	}
	x.request(t, x.c, chat+"/accept", `{"version":1}`, 404)
	x.request(t, x.a, chat+"/accept", `{"version":2}`, 400)
	x.request(t, x.a, chat+"/accept", `{"version":1}`, 200)
	x.request(t, x.a, chat, chatSend(1, testChatBody), 200)
	x.request(t, x.a, chat+"/report", `{"seq":1,"text":"synthetic own message"}`, 404)
	x.request(t, x.b, chat+"/report", `{"seq":9,"text":"synthetic nonexistent message"}`, 404)
	x.request(t, x.b, chat+"/report", `{"seq":1}`, 400)
	x.request(t, x.b, chat+"/report", fmt.Sprintf(`{"seq":1,"text":%q}`, strings.Repeat("a", 951)), 400)
	x.request(t, x.b, chat+"/report", `{"seq":1,"text":"synthetic reported message"}`, 200)
	x.request(t, x.b, chat+"/report", `{"seq":1,"text":"synthetic reported message"}`, 200)
	for range 2 {
		x.request(t, x.b, chat+"/report", `{"seq":0}`, 200)
	}
	x.request(t, x.b, chat+"/report", `{"seq":0}`, 429)
	restartPlay(t, x)
	list := fetchChat[map[string]any](t, x, x.a, "/games", "", 200)
	if list["chatRulesAccepted"] != true {
		t.Fatal("successful acceptance not reflected in capabilities")
	}
	state, err := readPlayState(filepath.Join(x.dir, playDirectory))
	if err != nil || len(state.Reports) != 2 || state.Reports[1].Seq != 1 ||
		state.Reports[1].UnverifiedText != "synthetic reported message" {
		t.Fatal("reports lost, changed or duplicated")
	}
	info, err := os.Stat(filepath.Join(x.dir, playDirectory, "state.json"))
	if err != nil || info.Mode().Perm() != 0600 {
		t.Fatal("report state file is not private")
	}
	var output bytes.Buffer
	if err := x.s.play.operate("list", "", x.now, &output); err != nil || strings.Contains(output.String(), state.Reports[1].UnverifiedText) {
		t.Fatal("operator list printed report text")
	}
	if err := x.s.play.operate("block", state.Reports[1].ID, x.now, &output); err != nil {
		t.Fatal(err)
	}
	restartPlay(t, x)
	code = fetchChat[map[string]string](t, x, x.a, chat, chatSend(2, testChatBody), 403)
	if code["error"] != "chat_blocked" {
		t.Fatal("operator block was not enforced after restart")
	}
	x.request(t, x.a, chat, "", 200)
	if err := x.s.play.operate("unblock", state.Reports[1].Target, x.now, &output); err != nil {
		t.Fatal(err)
	}
	x.request(t, x.a, chat, chatSend(2, testChatBody), 200)
	if err := x.s.play.operate("dismiss", state.Reports[0].ID, x.now, &output); err != nil {
		t.Fatal(err)
	}
	x.now = x.now.Add(playReportRetention + time.Hour)
	restartPlay(t, x)
	state, err = readPlayState(filepath.Join(x.dir, playDirectory))
	if err != nil || len(state.Reports) != 0 {
		t.Fatal("dismissed or expired reports survived")
	}
}
