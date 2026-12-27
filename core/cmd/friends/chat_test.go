package main

import (
	"encoding/base64"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"sync"
	"testing"
	"time"
)

const testChatKeyA = `{"key":"AAEC/w=="}`
const testChatKeyB = `{"key":"//79AA=="}`
const testChatBody = "AQD//w=="

func chatTLS(t *testing.T, x *table) {
	t.Helper()
	x.host.Close()
	x.host = httptest.NewTLSServer(transport{useTLS: true, hosted: true}.wrap(x.s))
}

func chatUUID(n int) string {
	return fmt.Sprintf("eaa07a99-a814-4447-8276-%012x", n)
}

func chatSend(n int, body string) string {
	return fmt.Sprintf(`{"id":%q,"body":%q}`, chatUUID(n), body)
}

func fetchChat[T any](t *testing.T, x *table, token, path, body string, status int) T {
	t.Helper()
	var result T
	response := x.request(t, token, path, body, status)
	if err := json.Unmarshal(response, &result); err != nil {
		t.Fatal(err)
	}
	return result
}

func TestChatHTTPSMembershipKeysAndRetry(t *testing.T) {
	x := newTable(t)
	chatTLS(t, x)
	wait := x.snap(t, x.a, "/games", createBody)
	path := "/games/" + wait.ID + "/chat"
	x.request(t, x.a, path, "", 404)
	x.request(t, x.b, path+"/key", testChatKeyA, 404)
	x.snap(t, x.b, "/join", invite(wait))
	x.request(t, x.c, path, "", 404)
	x.request(t, x.c, path, chatSend(0, testChatBody), 404)
	x.request(t, "", path, "", 401)

	empty := fetchChat[chatPage](t, x, x.a, path, "", 200)
	if empty.Room != wait.ID || empty.Seat != 0 || empty.Keys != [2]string{} || empty.Messages == nil || len(empty.Messages) != 0 || empty.More {
		t.Fatal("invalid initial chat")
	}
	x.request(t, x.a, path, chatSend(1, testChatBody), 409)
	x.request(t, x.a, path+"/key", testChatKeyA, 200)
	x.request(t, x.a, path+"/key", testChatKeyA, 200)
	bad := fetchChat[map[string]string](t, x, x.a, path+"/key", testChatKeyB, 409)
	if bad["error"] != chatKeyConflict.code {
		t.Fatal("wrong key conflict response")
	}
	x.request(t, x.a, path, chatSend(1, testChatBody), 409)
	x.request(t, x.b, path+"/key", testChatKeyB, 200)

	response := fetchChat[map[string]int](t, x, x.a, path, chatSend(1, testChatBody), 200)
	if response["seq"] != 1 {
		t.Fatal("missing original receipt")
	}
	x.restart(t)
	chatTLS(t, x)
	x.request(t, x.a, path+"/key", testChatKeyB, 409)
	retry := fetchChat[map[string]int](t, x, x.a, path, chatSend(1, testChatBody), 200)
	if retry["seq"] != 1 {
		t.Fatal("restart lost receipt")
	}
	conflicting := fetchChat[map[string]string](t, x, x.a, path, chatSend(1, "AP8="), 409)
	if conflicting["error"] != chatIDConflict.code {
		t.Fatal("different body was not rejected for known id")
	}
	second := fetchChat[map[string]int](t, x, x.b, path, chatSend(1, "AP8="), 200)
	if second["seq"] != 2 {
		t.Fatal("deduplication ignored seat")
	}
	got := fetchChat[chatPage](t, x, x.b, path+"?after=0", "", 200)
	want := chatPage{Room: wait.ID, Seat: 1, Keys: [2]string{"AAEC/w==", "//79AA=="}, Messages: []chatMessage{
		{Seq: 1, Seat: 0, ID: chatUUID(1), Body: testChatBody},
		{Seq: 2, Seat: 1, ID: chatUUID(1), Body: "AP8="},
	}}
	if !reflect.DeepEqual(got, want) {
		t.Fatal("persisted chat changed")
	}
	again := fetchChat[chatPage](t, x, x.b, path+"?after=2", "", 200)
	if len(again.Messages) != 0 || again.More || again.Messages == nil || again.Keys != want.Keys {
		t.Fatal("invalid empty page after last acknowledged seq")
	}
	info, err := os.Stat(filepath.Join(x.dir, "chat", wait.ID+".json"))
	if err != nil || info.Mode().Perm() != 0600 {
		t.Fatal("chat file permissions")
	}
	info, err = os.Stat(filepath.Join(x.dir, "chat"))
	if err != nil || info.Mode().Perm() != 0700 {
		t.Fatal("chat directory permissions")
	}
}

func TestChatRejectsMalformedPayloads(t *testing.T) {
	x := newTable(t)
	chatTLS(t, x)
	path := x.start(t) + "/chat"
	for _, body := range []string{
		`{"key":"AA==","text":"plain"}`, `{"key":"AA==","key":"AQ=="}`, `{"Key":"AA=="}`,
		`{"key":null}`, `{"key":12}`, `{"key":"abcd",}`, `{"key":"AA=="} {}`,
		`{"key":"x"}`, `{"key":"_w=="}`, `{"key":"AB=="}`, `{"key":"a b c"}`, `{"key":"AA==\n"}`,
	} {
		x.request(t, x.a, path+"/key", body, 400)
	}
	for _, query := range []string{"after=1&after=2", "after=1&seat=1", "foo=2", "after=-1", "after=", "after=9223372036854775808", "after=%zz"} {
		x.request(t, x.a, path+"?"+query, "", 400)
	}
	for _, body := range []string{
		`{"id":"EAA07A99-A814-4447-8276-000000000001","body":"AA=="}`,
		`{"id":"eaa07a99-a814-1447-8276-000000000001","body":"AA=="}`,
		chatSend(0, "plaintext!"),
		`{"id":"eaa07a99-a814-4447-8276-000000000001","body":"AA==","seat":1}`,
	} {
		x.request(t, x.b, path, body, 400)
	}
	largeKey := base64.StdEncoding.EncodeToString(make([]byte, chatKeyBytes+1))
	x.request(t, x.b, path+"/key", fmt.Sprintf(`{"key":%q}`, largeKey), 413)
	largeBody := base64.StdEncoding.EncodeToString(make([]byte, chatBodyBytes+1))
	x.request(t, x.b, path, chatSend(1, largeBody), 413)
	x.request(t, x.b, path, strings.Repeat(" ", chatHTTPBytes+1), 413)
	req, err := http.NewRequest("POST", x.host.URL+"/v1"+path, io.NopCloser(strings.NewReader(strings.Repeat(" ", chatHTTPBytes+1))))
	if err != nil {
		t.Fatal(err)
	}
	req.ContentLength = -1
	req.Header.Set("Authorization", "Bearer "+x.b)
	res, err := x.host.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	res.Body.Close()
	if res.StatusCode != 413 {
		t.Fatalf("oversized chunked POST got %d", res.StatusCode)
	}
	if _, err := os.Stat(filepath.Join(x.dir, "chat")); !os.IsNotExist(err) {
		t.Fatal("invalid requests wrote chat storage")
	}
}

func TestChatPagesAndConcurrentRoomCommit(t *testing.T) {
	x := newTable(t)
	chatTLS(t, x)
	room := x.start(t)
	path := room + "/chat"
	x.request(t, x.a, path+"/key", testChatKeyA, 200)
	x.request(t, x.b, path+"/key", testChatKeyB, 200)

	var wg sync.WaitGroup
	for i := range 34 {
		wg.Add(1)
		go func() {
			defer wg.Done()
			token := x.a
			if i%2 != 0 {
				token = x.b
			}
			status, _, err := x.raw(token, "POST", path, chatSend(i, testChatBody))
			if status != 200 || err != nil {
				t.Errorf("send %d got %d: %v", i, status, err)
			}
		}()
	}
	for i, order := range []string{french, german} {
		wg.Add(1)
		go func() {
			defer wg.Done()
			token := []string{x.a, x.b}[i]
			status, _, err := x.raw(token, "POST", room+"/orders", order)
			if status != 200 || err != nil {
				t.Errorf("order %d got %d: %v", i, status, err)
			}
		}()
	}
	wg.Wait()
	x.restart(t)
	chatTLS(t, x)
	if game := x.snap(t, x.a, room, ""); game.Step != 2 {
		t.Fatal("chat disturbed order commit")
	}
	first := fetchChat[chatPage](t, x, x.a, path, "", 200)
	second := fetchChat[chatPage](t, x, x.b, path+"?after=30", "", 200)
	if len(first.Messages) != 30 || !first.More || len(second.Messages) != 4 || second.More {
		t.Fatal("invalid pagination")
	}
	for i, message := range append(first.Messages, second.Messages...) {
		if message.Seq != i+1 {
			t.Fatal("concurrent writes reused seq")
		}
	}
	roomID := strings.TrimPrefix(room, "/games/")
	x.s.mu.Lock()
	r := x.s.rooms[roomID]
	r.Save.Finished, r.Deadline = true, 0
	err := x.s.commit(r)
	x.s.mu.Unlock()
	if err != nil {
		t.Fatal(err)
	}
	retry := first.Messages[0]
	token := []string{x.a, x.b}[retry.Seat]
	same := fetchChat[map[string]int](t, x, token, path, fmt.Sprintf(`{"id":%q,"body":%q}`, retry.ID, retry.Body), 200)
	if same["seq"] != retry.Seq {
		t.Fatal("finished game lost idempotent receipt")
	}
	x.request(t, token, path, chatSend(40, testChatBody), 409)
	x.request(t, token, path+"?after=34", "", 200)
}

func TestChatRateLimitsCountErrorsAndShareWiFi(t *testing.T) {
	x := newTable(t)
	chatTLS(t, x)
	room := x.start(t)
	path := room + "/chat"
	for range 30 {
		x.request(t, x.a, path+"/key", `{"key":"?"}`, 400)
		x.request(t, x.b, path+"/key", `{"key":"?"}`, 400)
	}
	x.request(t, x.a, path+"/key", testChatKeyA, 429)
	x.request(t, x.b, path+"/key", testChatKeyB, 429)
	for range 90 {
		x.request(t, x.a, path, "", 200)
		x.request(t, x.b, path, "", 200)
	}
	x.request(t, x.a, path, "", 429)
	x.request(t, x.b, path, "", 429)
	x.snap(t, x.a, room, "")
	x.now = x.now.Add(time.Minute)
	x.request(t, x.a, path+"/key", testChatKeyA, 200)
	x.request(t, x.b, path+"/key", testChatKeyB, 200)
}

func TestChatBadSidecarDoesNotBreakGame(t *testing.T) {
	x := newTable(t)
	chatTLS(t, x)
	room := x.start(t)
	id := strings.TrimPrefix(room, "/games/")
	dir := filepath.Join(x.dir, "chat")
	if err := os.Mkdir(dir, 0700); err != nil {
		t.Fatal(err)
	}
	file := filepath.Join(dir, id+".json")
	if err := os.WriteFile(file, []byte(`{"version":999}`), 0600); err != nil {
		t.Fatal(err)
	}
	x.restart(t)
	chatTLS(t, x)
	x.request(t, x.a, room+"/chat", "", 500)
	x.request(t, x.a, room+"/chat/key", testChatKeyA, 500)
	if b, err := os.ReadFile(file); err != nil || string(b) != `{"version":999}` {
		t.Fatal("failed operation changed sidecar")
	}
	x.snap(t, x.a, room+"/orders", french)
	if v := x.snap(t, x.b, room+"/orders", german); v.Step != 2 {
		t.Fatal("sidecar error stopped game")
	}
}

func TestChatStorageQuotasPreserveRetriesAndOtherSeat(t *testing.T) {
	var store chatStore
	dir := filepath.Join(t.TempDir(), "chat")
	const id = "153d272fa68305a7acec4a1cb50ab295"
	if err := store.setKey(dir, id, 0, "AA==", false, nil); err != nil {
		t.Fatal(err)
	}
	if err := store.setKey(dir, id, 1, "AQ==", false, nil); err != nil {
		t.Fatal(err)
	}
	for i := range chatSeatMessages {
		if _, err := store.append(dir, id, chatMessage{Seat: 0, ID: chatUUID(i), Body: testChatBody}, false, nil); err != nil {
			t.Fatal(err)
		}
	}
	retry := chatMessage{Seat: 0, ID: chatUUID(0), Body: testChatBody}
	if seq, err := store.append(dir, id, retry, false, nil); err != nil || seq != 1 {
		t.Fatalf("retry at quota got %d: %v", seq, err)
	}
	if _, err := store.append(dir, id, chatMessage{Seat: 0, ID: chatUUID(999), Body: testChatBody}, false, nil); err != chatFull {
		t.Fatalf("seat message limit: %v", err)
	}
	large := base64.StdEncoding.EncodeToString(make([]byte, chatBodyBytes))
	filled := chatSeatBodyBudget / len(large)
	for i := range filled {
		if _, err := store.append(dir, id, chatMessage{Seat: 1, ID: chatUUID(i), Body: large}, false, nil); err != nil {
			t.Fatal(err)
		}
	}
	if _, err := store.append(dir, id, chatMessage{Seat: 1, ID: chatUUID(filled), Body: large}, false, nil); err != chatFull {
		t.Fatalf("seat byte limit: %v", err)
	}
	sparse := filepath.Join(dir, ".chat-previous")
	f, err := os.Create(sparse)
	if err != nil {
		t.Fatal(err)
	}
	if err = f.Truncate(chatMaxDisk); err != nil {
		f.Close()
		t.Fatal(err)
	}
	if err = f.Close(); err != nil {
		t.Fatal(err)
	}
	const other = "253d272fa68305a7acec4a1cb50ab295"
	if err = store.setKey(dir, other, 0, "AA==", false, nil); err != chatCapacity {
		t.Fatalf("aggregate limit: %v", err)
	}
	if page, err := store.page(dir, other, 0, 0, nil); err != nil || page.Keys != [2]string{} {
		t.Fatal("quota failure registered key")
	}
	if err = os.Remove(sparse); err != nil {
		t.Fatal(err)
	}
	if err = store.setKey(dir, other, 0, "AA==", false, nil); err != nil {
		t.Fatal(err)
	}
}

func TestChatTransportOnlyHTTPS(t *testing.T) {
	x := newTable(t)
	room := x.start(t)
	path := "/v1" + room + "/chat"
	x.host.Close()
	x.host = httptest.NewServer(transport{}.wrap(x.s))
	x.request(t, x.a, room+"/chat", "", 404)
	x.snap(t, x.a, room, "")

	x.s.chat.behindProxy = true
	handler := transport{proxy: true, hosted: true}.wrap(x.s)
	probe := func(ip, proto string, status int) {
		t.Helper()
		r := httptest.NewRequest("GET", path, nil)
		r.RemoteAddr = ip
		r.Header.Set("Authorization", "Bearer "+x.a)
		r.Header.Set("X-Forwarded-Proto", proto)
		r.Header.Set("X-Waltz-Client-IP", "192.0.2.12")
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		res := w.Result()
		defer res.Body.Close()
		b, err := io.ReadAll(res.Body)
		if res.StatusCode != status || err != nil || !json.Valid(b) ||
			res.Header.Get("Cache-Control") != "no-store" || res.Header.Get("Content-Type") != "application/json" {
			t.Fatalf("forwarded chat: status %d want %d", res.StatusCode, status)
		}
	}
	probe("127.0.0.1:9090", "http", 401)
	probe("192.0.2.10:9090", "https", 401)
	probe("127.0.0.1:9090", "https", 200)
}
