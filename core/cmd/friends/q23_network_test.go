package main

import (
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"reflect"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

// q23DroppedReply closes the socket when the real handler first tries to write
// its reply. At that point the handler has finished processing the request.
type q23DroppedReply struct {
	http.ResponseWriter
	err error
}

func (w *q23DroppedReply) Write(body []byte) (int, error) {
	conn, _, err := http.NewResponseController(w.ResponseWriter).Hijack()
	if err == nil {
		err = conn.Close()
	}
	w.err = err
	return 0, io.ErrClosedPipe
}

func TestQ23OrderDisconnectAndRetry(t *testing.T) {
	for _, afterCommit := range []bool{false, true} {
		name := "truncated_request"
		if afterCommit {
			name = "dropped_reply"
		}
		t.Run(name, func(t *testing.T) {
			x := newTable(t)
			path := x.start(t)
			x.snap(t, x.a, path+"/orders", french)
			before := x.snap(t, x.b, path, "")
			roomFile := filepath.Join(x.dir, filepath.Base(path)+".json")
			initial := q23RoomFile(t, roomFile)

			// Keep the production handler and storage, with a different socket
			// so ordinary checks can still read the same server after the fault.
			handled := make(chan error, 1)
			host := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
				if afterCommit {
					dropped := &q23DroppedReply{ResponseWriter: w}
					x.s.ServeHTTP(dropped, req)
					handled <- dropped.err
					return
				}
				x.s.ServeHTTP(w, req)
				handled <- nil
			}))
			defer host.Close()
			addr := strings.TrimPrefix(host.URL, "http://")
			conn, err := net.DialTimeout("tcp", addr, 5*time.Second)
			if err != nil {
				t.Fatal(err)
			}
			defer conn.Close()
			if err := conn.SetDeadline(time.Now().Add(5 * time.Second)); err != nil {
				t.Fatal(err)
			}
			payload := german
			if !afterCommit {
				payload = german[:len(german)/2]
			}
			_, err = fmt.Fprintf(conn, "POST /v1%s/orders HTTP/1.1\r\nHost: %s\r\nAuthorization: Bearer %s\r\nContent-Type: application/json\r\nContent-Length: %d\r\n\r\n%s",
				path, addr, x.b, len(german), payload)
			if err != nil {
				t.Fatal("could not write synthetic HTTP request")
			}
			if afterCommit {
				var reply [1]byte
				if n, err := conn.Read(reply[:]); n != 0 || !errors.Is(err, io.EOF) {
					t.Fatalf("expected socket EOF before any reply, got %d bytes, %v", n, err)
				}
			} else if err := conn.Close(); err != nil {
				t.Fatal(err)
			}
			select {
			case err := <-handled:
				if err != nil {
					t.Fatal("could not close response socket:", err)
				}
			case <-time.After(5 * time.Second):
				t.Fatal("server did not finish the interrupted request")
			}

			committed := q23RoomFile(t, roomFile)
			x.restart(t)
			recovered := x.snap(t, x.b, path, "")
			if afterCommit {
				q23CheckBurgundy(t, recovered)
				if os.SameFile(initial, committed) {
					t.Fatal("finished turn was not committed before reply loss")
				}
			} else if !reflect.DeepEqual(before, recovered) || !os.SameFile(initial, committed) {
				t.Fatal("incomplete request changed pending orders or wrote room state")
			}
			result := x.snap(t, x.b, path+"/orders", german)
			q23CheckBurgundy(t, result)
			if afterCommit && (!reflect.DeepEqual(recovered, result) || !os.SameFile(committed, q23RoomFile(t, roomFile))) {
				t.Fatal("retry of committed request changed result or committed again")
			}
			once := q23RoomFile(t, roomFile)
			if retry := x.snap(t, x.b, path+"/orders", german); !reflect.DeepEqual(result, retry) || !os.SameFile(once, q23RoomFile(t, roomFile)) {
				t.Fatal("second retry changed result or committed again")
			}
			if peer := x.snap(t, x.a, path, ""); !reflect.DeepEqual(result.Last, peer.Last) || !reflect.DeepEqual(result.State.Units, peer.State.Units) {
				t.Fatal("players recovered different decisions or boards")
			}
			x.request(t, x.b, path+"/orders", `{"step":1,"orders":[]}`, 409)
		})
	}
}

func q23RoomFile(t *testing.T, path string) os.FileInfo {
	t.Helper()
	info, err := os.Stat(path)
	if err != nil {
		t.Fatal(err)
	}
	return info
}

func q23CheckBurgundy(t *testing.T, v snapshot) {
	t.Helper()
	if v.Step != 2 || v.Last == nil || v.Last.Before == nil || v.Last.Turns != 1 || len(v.Last.Phases) == 0 ||
		v.State.Phase == v.Last.Before.Phase || v.Ready || len(v.State.PendingOrders) != 0 {
		t.Fatal("expected one resolved turn and a clean new phase")
	}
	counts := map[string]int{}
	for _, order := range v.Last.Phases[0].Orders {
		if len(order.Order) == 3 && order.Order[1] == "Move" && order.Order[2] == "bur" {
			if (order.Nation == "France" && order.Order[0] == "par") || (order.Nation == "Germany" && order.Order[0] == "mun") {
				if order.Result != "bounce" {
					t.Fatal("expected Burgundy standoff")
				}
				counts[order.Nation]++
			}
		}
	}
	if counts["France"] != 1 || counts["Germany"] != 1 {
		t.Fatal("expected exactly one recorded order per player in the Burgundy standoff")
	}
}

func TestQ23ConcurrentResumeFromActivePlayers(t *testing.T) {
	x, path, _ := privateTable(t, 60)
	v := x.snap(t, x.a, path+"/start", "{}")
	for _, token := range []string{x.a, x.b, x.c} {
		v = command(t, x, token, path, v.Step, "pause")
	}
	if v.Table.Paused != "vote" || v.Deadline != 0 || len(v.Table.Active) != 3 {
		t.Fatal("expected all three active players in a vote pause")
	}
	x.now = x.now.Add(10 * time.Minute)
	base := x.now
	var clockReads atomic.Int64
	x.s.now = func() time.Time {
		return base.Add(time.Duration(clockReads.Add(1)) * time.Millisecond)
	}
	arrived := make(chan struct{}, 2)
	start := make(chan struct{})
	host := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
		arrived <- struct{}{}
		<-start
		x.s.ServeHTTP(w, req)
	}))
	defer host.Close()
	client := host.Client()
	client.Timeout = 5 * time.Second
	type reply struct {
		status int
		state  snapshot
		err    error
	}
	replies := make(chan reply, 2)
	var requests sync.WaitGroup
	for _, token := range []string{x.b, x.c} {
		requests.Go(func() {
			body := fmt.Sprintf(`{"action":"resume","step":%d}`, v.Step)
			req, err := http.NewRequest("POST", host.URL+"/v1"+path+"/control", strings.NewReader(body))
			if err != nil {
				replies <- reply{err: err}
				return
			}
			req.Header.Set("Authorization", "Bearer "+token)
			req.Header.Set("Content-Type", "application/json")
			resp, err := client.Do(req)
			if err != nil {
				replies <- reply{err: err}
				return
			}
			defer resp.Body.Close()
			var result snapshot
			raw, err := io.ReadAll(resp.Body)
			if err == nil && resp.StatusCode == 200 && !decode(raw, &result) {
				err = errors.New("invalid snapshot")
			}
			replies <- reply{status: resp.StatusCode, state: result, err: err}
		})
	}
	for range 2 {
		select {
		case <-arrived:
		case <-time.After(5 * time.Second):
			close(start)
			requests.Wait()
			t.Fatal("both HTTP requests must reach the barrier")
		}
	}
	close(start)
	requests.Wait()
	deadline := base.Add(time.Hour + time.Millisecond).UnixMilli()
	responders := make(map[string]bool)
	for range 2 {
		r := <-replies
		if r.err != nil || r.status != 200 {
			t.Fatalf("concurrent resume returned %d: %v", r.status, r.err)
		}
		if r.state.Table == nil || r.state.Table.Paused != "" || r.state.Step != v.Step || r.state.Deadline != deadline || !reflect.DeepEqual(r.state.Last, v.Last) {
			t.Fatal("resume changed phase or disagreed on first restart deadline")
		}
		responders[string(r.state.State.Human)] = true
	}
	if !responders["Germany"] || !responders["Austria"] {
		t.Fatal("race did not exercise two distinct active seats")
	}
	// Both handlers sample the clock. Only a commit samples it a third time.
	if got := clockReads.Load(); got != 3 {
		t.Fatalf("expected two handlers and one commit, got %d clock reads", got)
	}
	restartHosted(t, x)
	if restored := x.snap(t, x.b, path, ""); restored.Deadline != deadline || restored.Step != v.Step || restored.Table.Paused != "" ||
		!reflect.DeepEqual(restored.Last, v.Last) || !slices.Equal(restored.Table.Active, v.Table.Active) {
		t.Fatal("restart lost the shared resume state")
	}
}

func TestQ23AwayHoldAndBotReturn(t *testing.T) {
	for _, tc := range []struct {
		name       string
		seed       int64
		wantActive []string
	}{
		{"three_active_seats", 7, []string{"France", "Germany", "Austria"}},
		{"austria_eliminated", 69, []string{"France", "Germany"}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			checkQ23AwayHoldAndBotReturn(t, tc.seed, tc.wantActive)
		})
	}
}

func checkQ23AwayHoldAndBotReturn(t *testing.T, seed int64, wantActive []string) {
	t.Helper()
	x, path, _ := privateTable(t, 60)
	// Keep the actual invitation flow and seat assignments. Fix only the
	// opening seed so bot orders and the outcome of the return phase repeat.
	id := strings.TrimPrefix(path, "/games/")
	x.s.mu.Lock()
	r := x.s.rooms[id]
	r.Save.Seed = seed
	err := x.s.commit(r)
	x.s.mu.Unlock()
	if err != nil {
		t.Fatal(err)
	}
	v := x.snap(t, x.a, path+"/start", "{}")
	if v.Table.Limit != 2 {
		t.Fatal("expected two misses before substitution")
	}

	v = edgeExpireMissed(t, x, path, v)
	if v.Table.Missed != 1 || len(v.Table.Bots) != 0 {
		t.Fatal("first missed movement should leave France active")
	}
	// The first miss resolved the opening into another Movement phase.
	if v.State.Phase.Type != "Movement" {
		t.Fatal("expected movement for confirmed Hold")
	}
	hold := fmt.Sprintf(`{"step":%d,"orders":[["par","Hold"]]}`, v.Step)
	v = x.snap(t, x.a, path+"/orders", hold)
	if v.Table.Missed != 0 || !v.Ready {
		t.Fatal("confirmed Hold did not clear the missed turn")
	}
	restartHosted(t, x)
	if persisted := x.snap(t, x.a, path, ""); !reflect.DeepEqual(v, persisted) {
		t.Fatal("confirmed Hold or reset was lost on restart")
	}
	emptyOrders := func(step int) string {
		return fmt.Sprintf(`{"step":%d,"orders":[]}`, step)
	}
	x.snap(t, x.b, path+"/orders", emptyOrders(v.Step))
	v = x.snap(t, x.c, path+"/orders", emptyOrders(v.Step))
	for misses := 1; misses <= 2; misses++ {
		v = edgeExpireMissed(t, x, path, v)
		if v.Table.Missed != misses || len(v.Table.Bots) != misses-1 || v.Table.Paused != "" {
			t.Fatalf("unexpected substitution at %d missed movements", misses)
		}
	}
	if !slices.Equal(v.Table.Bots, []string{"France"}) {
		t.Fatal("only France should be controlled by a bot")
	}
	control := path + "/control"
	x.request(t, x.a, path+"/orders", emptyOrders(v.Step), 409)
	returnBody := fmt.Sprintf(`{"action":"return","step":%d}`, v.Step)
	v = x.snap(t, x.a, control, returnBody)
	v = x.snap(t, x.a, control, returnBody)
	restartHosted(t, x)
	v = x.snap(t, x.a, path, "")
	if !slices.Equal(v.Table.Returning, []string{"France"}) || !slices.Equal(v.Table.Bots, []string{"France"}) {
		t.Fatal("return must survive restart and wait for the phase boundary")
	}
	step := v.Step
	x.now = time.UnixMilli(v.Deadline)
	v = x.snap(t, x.a, path, "")
	if v.Step <= step || !slices.Contains(v.Table.Active, "France") || slices.Contains(v.Table.Bots, "France") ||
		slices.Contains(v.Table.Returning, "France") || v.Table.Missed != 0 {
		t.Fatalf("France did not regain control at the phase boundary: seed=%d, step=%d→%d, table=%+v", seed, step, v.Step, v.Table)
	}
	if !slices.Equal(v.Table.Active, wantActive) || len(v.Table.Bots) != 0 || len(v.Table.Returning) != 0 {
		t.Fatalf("unexpected seats after return: seed=%d, active=%v want %v, bots=%v, returning=%v",
			seed, v.Table.Active, wantActive, v.Table.Bots, v.Table.Returning)
	}
	if !slices.Contains(wantActive, "Austria") && v.State.SCCounts["Austria"] != 0 {
		t.Fatalf("eliminated Austria owns %d centres", v.State.SCCounts["Austria"])
	}
	if len(v.Legal.Tree) == 0 {
		t.Fatal("fixture must give the returning France a phase with legal orders")
	}

	restartHosted(t, x)
	if persisted := x.snap(t, x.a, path, ""); !reflect.DeepEqual(v, persisted) {
		t.Fatal("returning seat was not persisted")
	}
	reclaimed := x.snap(t, x.a, path+"/orders", emptyOrders(v.Step))
	if !reclaimed.Ready && reclaimed.Step <= v.Step {
		t.Fatal("reclaimed player could not confirm orders")
	}
}

func TestQ23AllAwayPauseAndResume(t *testing.T) {
	x, path, _ := privateTable(t, 60)
	v := x.snap(t, x.a, path+"/start", "{}")
	for miss := 1; miss <= 2; miss++ {
		if v.State.Phase.Type != "Movement" {
			t.Fatal("expected opening movement phase")
		}
		before := v
		x.now = time.UnixMilli(v.Deadline)
		v = x.snap(t, x.a, path, "")
		if miss == 1 {
			if v.Step != before.Step+1 || v.Table.Paused != "" || v.Table.Missed != 1 ||
				len(v.Table.Active) != 3 || len(v.Table.Bots) != 0 {
				t.Fatal("first missed turn should advance once with all three players active")
			}
			continue
		}
		if v.Step != before.Step || v.State.Phase != before.State.Phase ||
			!reflect.DeepEqual(v.Last, before.Last) || v.Deadline != 0 {
			t.Fatal("all-away pause changed a phase or left its timer running")
		}
	}
	if v.Table.Paused != "empty" || len(v.Table.Bots) != 3 || len(v.Table.Active) != 0 {
		t.Fatal("table did not pause after all players went away")
	}
	x.now = x.now.Add(96 * time.Hour)
	restartHosted(t, x)
	if persisted := x.snap(t, x.a, path, ""); !reflect.DeepEqual(v, persisted) {
		t.Fatal("all-away pause did not survive elapsed time and restart")
	}
	resumed := command(t, x, x.a, path, v.Step, "resume")
	if resumed.Table.Paused != "" || resumed.Step != v.Step || resumed.Table.Missed != 0 ||
		!slices.Equal(resumed.Table.Active, []string{"France"}) || len(resumed.Table.Bots) != 2 ||
		resumed.Deadline != x.now.Add(time.Hour).UnixMilli() || !reflect.DeepEqual(resumed.Last, v.Last) {
		t.Fatal("resume must restart the same phase with only France back")
	}
	restartHosted(t, x)
	if persisted := x.snap(t, x.a, path, ""); !reflect.DeepEqual(resumed, persisted) {
		t.Fatal("restart lost the resumed phase")
	}
	final := x.snap(t, x.a, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, resumed.Step))
	if final.Step <= resumed.Step || len(final.Table.Bots) != 2 || !slices.Equal(final.Table.Active, []string{"France"}) {
		t.Fatal("resumed player could not advance the phase with both bots")
	}
}
