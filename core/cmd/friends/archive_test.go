package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"testing"
	"time"

	"greatpowers/core/variants"
)

func archiveTestPlayer(t *testing.T, token string) fingerprint {
	t.Helper()
	bytes, err := hex.DecodeString(token)
	if err != nil {
		t.Fatal(err)
	}
	return sha256.Sum256(bytes)
}

func archiveTestExpand(t *testing.T) *expandConfig {
	t.Helper()
	entry, ok := variants.Get("classical")
	if !ok {
		t.Fatal("missing map")
	}
	return &expandConfig{variant: entry, nation: "France", minutes: 1}
}

func TestHostedArchivedInvitesMakeRoomUnderPressure(t *testing.T) {
	x := newHostedTable(t)
	var oldest, newest room
	var lastRequest, lastToken string
	token := archiveTestPlayer(t, x.a)
	for i := range hostedSavedRoomLimit {
		lastRequest, lastToken = newRequestID(), key()
		token = archiveTestPlayer(t, lastToken)
		v, err := x.s.create(token, lastRequest, x.now.UnixMilli(), archiveTestExpand(t))
		if err != nil {
			t.Fatal(err)
		}
		if _, err = x.s.cancel(token, v.ID, []byte("{}"), x.now.UnixMilli()); err != nil {
			t.Fatal(err)
		}
		newest = x.s.rooms[v.ID]
		if i == 0 {
			oldest = newest
			// Keep one old cancellation, with 63 recent receipts under protection.
			oldest.ClosedAt = x.now.Add(-closedInviteRetention).UnixMilli()
			if err = x.s.commit(oldest); err != nil {
				t.Fatal(err)
			}
		}
	}
	restartHosted(t, x)
	if len(x.s.rooms) != hostedSavedRoomLimit {
		t.Fatal("pressure fixture not loaded")
	}
	before, err := os.ReadFile(filepath.Join(x.dir, oldest.ID+".json"))
	if err != nil {
		t.Fatal(err)
	}
	fresh := hostedCreate(t, x, "classical", "France")
	if fresh.ID == oldest.ID || len(x.s.rooms) != hostedSavedRoomLimit {
		t.Fatal("archive did not make one room of space")
	}
	archive := filepath.Join(x.dir, "archive", oldest.ID, oldest.ID+".json")
	after, err := os.ReadFile(archive)
	if err != nil || !bytes.Equal(before, after) {
		t.Fatal("archive altered or lost the room")
	}
	if info, err := os.Stat(archive); err != nil || info.Mode().Perm() != 0600 {
		t.Fatal("room archive permissions")
	}
	for _, dir := range []string{filepath.Join(x.dir, "archive"), filepath.Dir(archive)} {
		if info, err := os.Stat(dir); err != nil || info.Mode().Perm() != 0700 {
			t.Fatal("archive directory permissions")
		}
	}
	if _, err := os.Lstat(filepath.Join(x.dir, oldest.ID+".json")); !os.IsNotExist(err) {
		t.Fatal("old room still active")
	}
	// One open room and 63 recent cancellations block only until their retention ends.
	x.request(t, x.b, "/games", hostedCreateInput(newRequestID(), "classical", "France", 1), 409)
	retry := x.snap(t, lastToken, "/games", hostedCreateInput(lastRequest, "classical", "France", 1))
	if retry.ID != newest.ID || retry.Status != "cancelled" {
		t.Fatal("a recent create receipt was rotated out")
	}
	restartHosted(t, x)
	if _, exists := x.s.rooms[oldest.ID]; exists {
		t.Fatal("archive was unexpectedly loaded into memory")
	}
	x.now = x.now.Add(closedInviteRetention + time.Second)
	hostedCreate(t, x, "classical", "France")
}

func TestHostedArchiveCandidateOrderAndRetention(t *testing.T) {
	x := newHostedTable(t)
	now := x.now.UnixMilli()
	x.s.rooms = map[string]room{
		"live":          {Step: 1, Deadline: now + 1000},
		"waiting":       {ExpiresAt: now + 1000},
		"recent":        {Cancelled: true, ClosedAt: now - closedInviteRetention.Milliseconds() + 1},
		"expire":        {ExpiresAt: now - closedInviteRetention.Milliseconds()},
		"old":           {Cancelled: true, ClosedAt: now - closedInviteRetention.Milliseconds() - 500},
		"finished-late": {ClosedAt: now - finishedRoomRetention.Milliseconds() + 1},
		"finished-old":  {ClosedAt: now - finishedRoomRetention.Milliseconds()},
		"legacy-old":    {},
	}
	recentFinish := x.s.rooms["finished-late"]
	recentFinish.Save.Finished = true
	x.s.rooms["finished-late"] = recentFinish
	oldFinish := x.s.rooms["finished-old"]
	oldFinish.Save.Finished = true
	x.s.rooms["finished-old"] = oldFinish
	legacyFinish := x.s.rooms["legacy-old"]
	legacyFinish.Save.Finished = true
	x.s.rooms["legacy-old"] = legacyFinish
	x.s.roomModified["legacy-old"] = now - finishedRoomRetention.Milliseconds() - 500
	var actual []string
	for _, r := range x.s.archivalCandidates(now) {
		actual = append(actual, r.id)
	}
	want := []string{"old", "expire", "legacy-old", "finished-old"}
	if !slices.Equal(actual, want) {
		t.Fatalf("archive priority = %v, want %v", actual, want)
	}
}

func TestHostedArchivePairChatAndRecoverInterruptedMove(t *testing.T) {
	x := newHostedTable(t)
	host := hostedCreate(t, x, "classical", "France")
	x.snap(t, x.b, "/join", hostedJoinInput(host.Code, "Germany"))
	pair := host.ID + "_0_1"
	chat := "/games/" + pair + "/chat"
	x.request(t, x.a, chat+"/key", testChatKeyA, 200)
	x.request(t, x.b, chat+"/key", testChatKeyB, 200)
	x.request(t, x.a, chat, chatSend(3, testChatBody), 200)
	r := x.s.rooms[host.ID]
	r.Save.Finished, r.Save.Draw, r.Deadline = true, true, 0
	r.ClosedAt = x.now.Add(-finishedRoomRetention).UnixMilli()
	if err := x.s.commit(r); err != nil {
		t.Fatal(err)
	}
	dir := filepath.Join(x.dir, "chat")
	activeFile := filepath.Join(dir, pair+".json")
	before, err := os.ReadFile(activeFile)
	if err != nil {
		t.Fatal(err)
	}
	if err = x.s.archiveRoom(r); err != nil {
		t.Fatal(err)
	}
	archivedFile := filepath.Join(x.dir, "archive", host.ID, "chat", pair+".json")
	after, err := os.ReadFile(archivedFile)
	if err != nil || !bytes.Equal(before, after) {
		t.Fatal("archive changed chat data")
	}
	x.request(t, x.a, chat, "", 404)
	// A request that authorized before archival can no longer reopen storage.
	err = x.s.chat.store.setKey(dir, pair, 0, "AA==", false, r.archived)
	if err != notFound {
		t.Fatal("old authorization could mutate archived chat")
	}
	if _, err = os.Lstat(activeFile); !os.IsNotExist(err) {
		t.Fatal("archived request recreated a chat file")
	}

	// Model a process exit immediately after moving the game but before its chat.
	x.host.Close()
	if err = os.Rename(archivedFile, activeFile); err != nil {
		t.Fatal(err)
	}
	restartHosted(t, x)
	again, err := os.ReadFile(archivedFile)
	if err != nil || !bytes.Equal(before, again) {
		t.Fatal("restart lost chat after an interrupted archive")
	}
	if _, err = os.Lstat(activeFile); !os.IsNotExist(err) {
		t.Fatal("restart did not finish interrupted chat archival")
	}
}

func TestHostedExpandedChatDisabledInPrivateModeAfterRestart(t *testing.T) {
	x := newHostedTable(t)
	host := hostedCreate(t, x, "coldwar", "NATO")
	x.snap(t, x.b, "/join", hostedJoinInput(host.Code, "USSR"))
	x.restart(t)
	chatTLS(t, x)
	x.request(t, x.a, "/games/"+host.ID+"/chat", "", 404)
	x.request(t, x.a, "/games/"+host.ID+"_0_1/chat", "", 404)
	x.request(t, x.a, "/games/"+host.ID, "", 404)
}

func TestHostedArchiveDoesNotOverwriteStoredCopy(t *testing.T) {
	x := newHostedTable(t)
	host := hostedCreate(t, x, "classical", "France")
	r := x.s.rooms[host.ID]
	r.Cancelled, r.ClosedAt = true, x.now.Add(-closedInviteRetention).UnixMilli()
	if err := x.s.commit(r); err != nil {
		t.Fatal(err)
	}
	archiveDir := filepath.Join(x.dir, "archive", r.ID)
	if err := os.MkdirAll(archiveDir, 0700); err != nil {
		t.Fatal(err)
	}
	target := filepath.Join(archiveDir, r.ID+".json")
	if err := os.WriteFile(target, []byte("older copy"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := x.s.archiveRoom(r); !errors.Is(err, archiveUnavailable) {
		t.Fatalf("archive collision error = %v", err)
	}
	if data, err := os.ReadFile(target); err != nil || string(data) != "older copy" {
		t.Fatal("archive overwrote existing data")
	}
	if _, exists := x.s.rooms[r.ID]; !exists || r.archived.Load() {
		t.Fatal("failed archive removed live room state or authorization")
	}
}

func TestHostedRoomLoadAndReservationBounds(t *testing.T) {
	x := newHostedTable(t)
	now := x.now.UnixMilli()
	x.s.rooms["live"] = room{Step: 1, Deadline: now + 1}
	x.s.roomBytes["live"] = 1
	x.s.rooms["done"] = room{Cancelled: true, ClosedAt: now}
	x.s.roomBytes["done"] = hostedStoredBytes - hostedRoomBytes
	if x.s.canAddRoom(now) {
		t.Fatal("active room was budgeted by its small current size")
	}

	dir := filepath.Join(t.TempDir(), "rooms")
	if err := os.Mkdir(dir, 0700); err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(dir, "11111111111111111111111111111111.json")
	f, err := os.OpenFile(path, os.O_EXCL|os.O_CREATE|os.O_WRONLY, 0600)
	if err != nil {
		t.Fatal(err)
	}
	if err := f.Truncate(hostedRoomBytes + 1); err != nil {
		f.Close()
		t.Fatal(err)
	}
	if err := f.Close(); err != nil {
		t.Fatal(err)
	}
	if _, err := openRoomStore(dir, time.Minute, time.Hour, true); err == nil || err.Error() != "invalid room file permissions or size" {
		t.Fatalf("oversized hosted file accepted: %v", err)
	}
}

func TestHostedTimerQueuesOverlappingDeadlinesAcrossRestart(t *testing.T) {
	x := newHostedTable(t)
	tokens := []string{x.a, x.b, x.c}
	var paths []string
	for _, token := range tokens {
		host := x.snap(t, token, "/games", hostedCreateInput(newRequestID(), "classical", "France", 1))
		path := "/games/" + host.ID
		view := x.snap(t, token, path+"/start", "{}")
		if view.Deadline != x.now.Add(time.Minute).UnixMilli() {
			t.Fatal("unexpected starting deadline")
		}
		paths = append(paths, path)
	}
	x.now = x.now.Add(time.Minute)
	if err := x.s.tick(); err != nil {
		t.Fatal(err)
	}
	advanced := 0
	for _, path := range paths {
		if x.s.rooms[filepath.Base(path)].Step == 2 {
			advanced++
		}
	}
	if advanced != 2 {
		t.Fatalf("first tick resolved %d rooms", advanced)
	}
	restartHosted(t, x)
	if err := x.s.tick(); err != nil {
		t.Fatal(err)
	}
	for i, path := range paths {
		if x.s.rooms[filepath.Base(path)].Step != 2 {
			t.Fatal("timer did not resume a queued room after restart")
		}
		actual := x.snap(t, tokens[i], path, "")
		if actual.Step != 2 || actual.Deadline != x.now.Add(time.Minute).UnixMilli() || actual.Last == nil {
			t.Fatal("restart lost, repeated or shortened a due phase")
		}
	}
}
