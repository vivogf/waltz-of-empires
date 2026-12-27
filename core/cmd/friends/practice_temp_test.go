package main

import (
	"encoding/json"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestPracticeStartupRemovesOnlyOwnTemporaryFiles(t *testing.T) {
	if !playLockSupported {
		t.Skip("Play store locking requires Linux or macOS")
	}
	data := filepath.Join(t.TempDir(), "rooms")
	now := time.Now()
	s, moderation := openTempTestStore(t, data, now, true)
	host, guest := key(), key()
	created := tempTestRequest(t, s, host, "POST", "/v1/games", practiceRequest(newRequestID(), guest))
	var room snapshot
	if err := json.Unmarshal(created, &room); err != nil {
		t.Fatal(err)
	}
	path := "/v1/games/" + room.ID
	tempTestRequest(t, s, guest, "POST", "/v1/join", tableJoinInput(room.Code, "France"))
	tempTestRequest(t, s, host, "POST", path+"/start", "{}")
	chat := path + "_0_1/chat"
	tempTestRequest(t, s, host, "POST", chat+"/key", testChatKeyA)
	tempTestRequest(t, s, guest, "POST", chat+"/key", testChatKeyB)
	tempTestRequest(t, s, host, "POST", chat+"/accept", `{"version":1}`)
	tempTestRequest(t, s, host, "POST", chat, chatSend(1, testChatBody))
	before := tempTestRequest(t, s, guest, "GET", chat, "")
	beforeRoom := tempTestRequest(t, s, host, "GET", path, "")
	beforeList := tempTestRequest(t, s, host, "GET", "/v1/games", "")
	if err := moderation.close(); err != nil {
		t.Fatal(err)
	}

	chatDir := filepath.Join(data, "chat")
	modDir := filepath.Join(data, playDirectory)
	torn := []string{
		writeTempTestFile(t, data, ".room-"),
		writeTempTestFile(t, chatDir, ".chat-"),
		writeTempTestFile(t, modDir, ".moderation-"),
	}
	keep := []string{
		writeTempTestFile(t, data, ".chat-"),
		writeTempTestFile(t, chatDir, ".room-"),
		writeTempTestFile(t, modDir, ".chat-"),
		filepath.Join(data, ".room-note"),
		filepath.Join(data, ".room-01"),
		filepath.Join(data, ".room-4294967296"),
		filepath.Join(data, ".room-17-copy"),
	}
	for _, path := range keep[3:] {
		if err := os.WriteFile(path, []byte("unrelated"), 0600); err != nil {
			t.Fatal(err)
		}
	}
	shared := writeTempTestFile(t, chatDir, ".chat-")
	if err := os.Chmod(shared, 0640); err != nil {
		t.Fatal(err)
	}
	other := filepath.Join(t.TempDir(), "unrelated")
	if err := os.WriteFile(other, []byte("outside"), 0600); err != nil {
		t.Fatal(err)
	}
	link := filepath.Join(chatDir, ".chat-1")
	hard := filepath.Join(chatDir, ".chat-2")
	folder := filepath.Join(chatDir, ".chat-3")
	for _, err := range []error{os.Symlink(other, link), os.Link(other, hard), os.Mkdir(folder, 0700)} {
		if err != nil {
			t.Fatal(err)
		}
	}
	keep = append(keep, other, shared, link, hard, folder)

	restored, _ := openTempTestStore(t, data, now, true)
	for _, name := range torn {
		if _, err := os.Lstat(name); !os.IsNotExist(err) {
			t.Errorf("torn file survived startup: %s (%v)", filepath.Base(name), err)
		}
	}
	for _, name := range keep {
		if _, err := os.Lstat(name); err != nil {
			t.Errorf("unrelated entry changed: %s (%v)", filepath.Base(name), err)
		}
	}
	if after := tempTestRequest(t, restored, guest, "GET", chat, ""); string(after) != string(before) {
		t.Fatal("startup changed committed practice chat")
	}
	if after := tempTestRequest(t, restored, host, "GET", path, ""); string(after) != string(beforeRoom) {
		t.Fatal("startup changed the committed practice room")
	}
	if after := tempTestRequest(t, restored, host, "GET", "/v1/games", ""); string(after) != string(beforeList) {
		t.Fatal("startup changed committed practice consent or room list")
	}
}

func TestPracticeTemporaryCleanupRequiresItsOwnStore(t *testing.T) {
	if !playLockSupported {
		t.Skip("Play store locking requires Linux or macOS")
	}
	now := time.Now()
	ordinary := filepath.Join(t.TempDir(), "ordinary")
	_, moderation := openTempTestStore(t, ordinary, now, false)
	if err := moderation.close(); err != nil {
		t.Fatal(err)
	}
	ordinaryTemp := writeTempTestFile(t, ordinary, ".room-")
	openTempTestStore(t, ordinary, now, false)
	if _, err := os.Lstat(ordinaryTemp); err != nil {
		t.Fatal("normal Play modified a file during recovery")
	}

	practice := filepath.Join(t.TempDir(), "practice")
	_, practiceModeration := openTempTestStore(t, practice, now, true)
	foreign := t.TempDir()
	if err := os.Chmod(foreign, 0700); err != nil {
		t.Fatal(err)
	}
	foreignTemp := writeTempTestFile(t, foreign, ".room-")
	if _, err := openRoomStoreMode(foreign, time.Hour, time.Hour, true, practiceModeration); err == nil {
		t.Fatal("practice opened a directory outside the one it locked")
	}
	if _, err := os.Lstat(foreignTemp); err != nil {
		t.Fatal("practice modified a file outside its store")
	}
	foreignChat := writeTempTestFile(t, foreign, ".chat-")
	if err := os.Symlink(foreign, filepath.Join(practice, "chat")); err != nil {
		t.Fatal(err)
	}
	if err := practiceModeration.close(); err != nil {
		t.Fatal(err)
	}
	openTempTestStore(t, practice, now, true)
	if _, err := os.Lstat(foreignChat); err != nil {
		t.Fatal("practice followed a symlinked chat directory")
	}
}

func openTempTestStore(t *testing.T, data string, now time.Time, practice bool) (*server, *playModeration) {
	t.Helper()
	moderation, err := openPlayModerationMode(data, now, true, practice)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { moderation.close() })
	s, err := openRoomStoreMode(data, time.Hour, time.Hour, true, moderation)
	if err != nil {
		t.Fatal(err)
	}
	s.hosted, err = newHostedAccess("any", "", false)
	if err != nil {
		t.Fatal(err)
	}
	return s, moderation
}

func writeTempTestFile(t *testing.T, dir, prefix string) string {
	t.Helper()
	f, err := os.CreateTemp(dir, prefix)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := f.WriteString(`{"partial":`); err != nil {
		f.Close()
		t.Fatal(err)
	}
	if err := f.Close(); err != nil {
		t.Fatal(err)
	}
	return f.Name()
}

func tempTestRequest(t *testing.T, s *server, token, method, path, body string) []byte {
	t.Helper()
	req := httptest.NewRequest(method, path, strings.NewReader(body))
	req.Header.Set("Authorization", "Bearer "+token)
	rec := httptest.NewRecorder()
	s.ServeHTTP(rec, req)
	if rec.Code != 200 {
		t.Fatalf("%s got %d", method, rec.Code)
	}
	return rec.Body.Bytes()
}
