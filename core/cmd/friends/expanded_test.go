package main

import (
	"bytes"
	"encoding/hex"
	"fmt"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"sync"
	"testing"
	"time"

	"greatpowers/core/internal/game"
	"greatpowers/core/variants"
)

func newHostedTable(t *testing.T) *table {
	t.Helper()
	x := newTable(t)
	enableHosted(t, x)
	return x
}

func enableHosted(t *testing.T, x *table) {
	t.Helper()
	access, err := newHostedAccess("any", "", false)
	if err != nil {
		t.Fatal(err)
	}
	x.s.hosted = access
	chatTLS(t, x)
}

func restartHosted(t *testing.T, x *table) {
	t.Helper()
	x.host.Close()
	s, err := openRoomStore(x.dir, 10*time.Second, time.Minute, true)
	if err != nil {
		t.Fatal(err)
	}
	s.now = func() time.Time { return x.now }
	x.s = s
	enableHosted(t, x)
}

func hostedCreateInput(request, variant, nation string, minutes int) string {
	return fmt.Sprintf(`{"requestId":%q,"variant":%q,"nation":%q,"phaseMinutes":%d}`, request, variant, nation, minutes)
}

func hostedJoinInput(code, nation string) string {
	return fmt.Sprintf(`{"code":%q,"nation":%q}`, code, nation)
}

func hostedCreate(t *testing.T, x *table, variant, nation string) snapshot {
	t.Helper()
	v := x.snap(t, x.a, "/games", hostedCreateInput(newRequestID(), variant, nation, 1))
	if v.ExpandedSnapshot == nil || v.PhaseMinutes != 1 || len(v.People) != 1 || v.People[0] != nation ||
		v.InviteCode != v.Code || len(v.Code) != 8 || v.Status != "waiting" || v.Step != 0 || v.Deadline != 0 {
		t.Fatal("invalid expanded waiting snapshot")
	}
	return v
}

func hostedPreview(t *testing.T, x *table, token, code string) lobbyPreview {
	t.Helper()
	return fetchChat[lobbyPreview](t, x, token, "/preview", fmt.Sprintf(`{"code":%q}`, code), 200)
}

func TestHostedExpandedEveryPickerMapAndAllHumanSeats(t *testing.T) {
	maps := 0
	for _, variant := range variants.All() {
		entry, allowed := variants.GetFriends(variant.ID)
		if !allowed {
			continue
		}
		maps++
		t.Run(entry.ID, func(t *testing.T) {
			x := newHostedTable(t)
			nations := entry.SortedNations()
			host := hostedCreate(t, x, entry.ID, string(nations[0]))
			preview := hostedPreview(t, x, x.c, strings.ToLower(host.Code))
			if preview.Variant != entry.ID || preview.PhaseMinutes != 1 || preview.Status != "waiting" || len(preview.Available) != len(nations)-1 {
				t.Fatal("invalid preview for picker map")
			}
			tokens := []string{x.a}
			var deadline int64
			for i, nation := range nations[1:] {
				token := key()
				tokens = append(tokens, token)
				member := x.snap(t, token, "/join", hostedJoinInput(host.Code, string(nation)))
				if len(member.People) != i+2 || member.People[i+1] != string(nation) || member.Step != 1 ||
					member.State.Human != string(nation) || member.Status != "running" || member.Code != "" {
					t.Fatal("invalid guest snapshot")
				}
				if i == 0 {
					deadline = member.Deadline
					if deadline != x.now.Add(time.Minute).UnixMilli() {
						t.Fatal("first guest did not start")
					}
				} else if member.Deadline != deadline {
					t.Fatal("joining reset the current deadline")
				}
			}
			room := "/games/" + host.ID
			v := x.snap(t, x.a, room, "")
			if v.InviteCode != "" || len(v.Available) != 0 {
				t.Fatal("full room can still be advertised")
			}
			x.request(t, x.c, "/preview", invite(host), 404)
			x.request(t, x.c, room, "", 404)
			restartHosted(t, x)
			for i, token := range tokens {
				joined := x.snap(t, token, room, "")
				if joined.State.Variant != entry.ID || joined.State.Human != string(nations[i]) || len(joined.People) != len(nations) {
					t.Fatal("restart lost a claimed seat")
				}
				if joined.Step == 1 && len(joined.Legal.Tree) > 0 {
					v = x.snap(t, token, room+"/orders", `{"step":1,"orders":[]}`)
				}
			}
			if v.Step <= 1 || v.Last == nil {
				t.Fatal("all-human phase did not resolve")
			}
			for _, phase := range v.Last.Phases {
				if len(phase.BotThinkMs) != 0 {
					t.Fatal("bot chose an order in an all-human room")
				}
			}
		})
	}
	if maps != 12 {
		t.Fatalf("expected all 12 online picker scenarios, got %d", maps)
	}
}

func TestHostedExpandedOrdersAndReadinessPrivate(t *testing.T) {
	x := newHostedTable(t)
	host := hostedCreate(t, x, "classical", "France")
	x.snap(t, x.b, "/join", hostedJoinInput(host.Code, "Germany"))
	x.snap(t, x.c, "/join", hostedJoinInput(host.Code, "England"))
	path := "/games/" + host.ID

	x.snap(t, x.a, path+"/orders", french)
	restartHosted(t, x)
	member := x.snap(t, x.b, path, "")
	if member.Ready || member.OpponentReady || !reflect.DeepEqual(member.Confirmed, []string{"France"}) ||
		len(member.State.PendingOrders) != 0 {
		t.Fatal("wrong readiness or another nation's orders leaked")
	}
	creator := x.snap(t, x.a, path, "")
	if !creator.Ready || creator.OpponentReady || len(creator.State.PendingOrders["France"]) != 1 {
		t.Fatal("creator's accepted orders missing")
	}
	x.snap(t, x.b, path+"/orders", german)
	guest := x.snap(t, x.c, path, "")
	if guest.Ready || !guest.OpponentReady || !reflect.DeepEqual(guest.Confirmed, []string{"France", "Germany"}) ||
		len(guest.State.PendingOrders) != 0 {
		t.Fatal("readiness did not reflect both other players")
	}
	x.request(t, key(), path, "", 404)
	finished := x.snap(t, x.c, path+"/orders", `{"step":1,"orders":[["lon","Move","nth"]]}`)
	if finished.Last == nil || finished.Step != 2 || len(finished.Last.Before.PendingOrders) != 0 {
		t.Fatal("decision or replay leaked pending orders")
	}
}

func TestHostedExpandedStartAndJoinAfterDeadline(t *testing.T) {
	x := newHostedTable(t)
	host := hostedCreate(t, x, "classical", "France")
	path := "/games/" + host.ID
	x.request(t, x.b, path+"/start", "{}", 404)
	started := x.snap(t, x.a, path+"/start", "{}")
	if started.Step != 1 || started.Status != "running" || started.InviteCode != host.Code {
		t.Fatal("host cannot start with bots")
	}
	x.now = x.now.Add(31 * time.Second)
	guest := x.snap(t, x.b, "/join", hostedJoinInput(host.Code, "Germany"))
	if guest.Deadline != started.Deadline {
		t.Fatal("joining reset the running deadline")
	}
	x.now = x.now.Add(30 * time.Second)
	joinedLate := x.snap(t, x.c, "/join", hostedJoinInput(host.Code, "England"))
	if joinedLate.Step < 2 || joinedLate.Last == nil {
		t.Fatal("join skipped the expired phase")
	}
	if _, wasBot := joinedLate.Last.Phases[0].BotThinkMs["England"]; !wasBot {
		t.Fatal("late join changed who gave the previous phase's orders")
	}
	if _, wasBot := joinedLate.Last.Phases[0].BotThinkMs["France"]; wasBot {
		t.Fatal("deadline gave France to a bot")
	}
	x.now = x.now.Add(17 * time.Second)
	again := x.snap(t, x.a, path+"/start", "{}")
	if again.Step != joinedLate.Step || again.Deadline != joinedLate.Deadline {
		t.Fatal("idempotent start reset the new phase")
	}
	x.now = x.now.Add(time.Minute)
	secondRetry := x.snap(t, x.a, path+"/start", "{}")
	if secondRetry.Step <= again.Step {
		t.Fatal("retry of start ignored an expired phase")
	}
}

func TestHostedExpandedConcurrentClaimsAndCreateReplay(t *testing.T) {
	x := newHostedTable(t)
	reqID := newRequestID()
	body := hostedCreateInput(reqID, "classical", "France", 1)
	created := x.snap(t, x.a, "/games", body)
	x.request(t, x.a, "/games", hostedCreateInput(reqID, "classical", "Italy", 1), 409)
	hosts := make([]string, 2)
	var wg sync.WaitGroup
	for i, token := range []string{x.b, x.c} {
		wg.Add(1)
		go func() {
			defer wg.Done()
			status, _, err := x.raw(token, "POST", "/join", hostedJoinInput(created.Code, "Germany"))
			if err != nil || status != 200 && status != 409 {
				t.Errorf("claim got %d: %v", status, err)
			}
			if status == 200 {
				hosts[i] = token
			}
		}()
	}
	wg.Wait()
	if (hosts[0] == "") == (hosts[1] == "") {
		t.Fatal("one claim must win")
	}
	winner, loser := x.b, x.c
	if hosts[1] != "" {
		winner, loser = x.c, x.b
	}
	restartHosted(t, x)
	replay := x.snap(t, winner, "/join", hostedJoinInput(created.Code, "Germany"))
	if replay.ID != created.ID || replay.State.Human != "Germany" {
		t.Fatal("lost join receipt after restart")
	}
	x.request(t, winner, "/join", hostedJoinInput(created.Code, "England"), 409)
	x.snap(t, loser, "/join", hostedJoinInput(created.Code, "England"))
	recreated := x.snap(t, x.a, "/games", body)
	if recreated.ID != created.ID || recreated.InviteCode != created.Code {
		t.Fatal("create retry changed the room or invite")
	}
}

func TestHostedExpandedPairChatMembershipAndStorage(t *testing.T) {
	x := newHostedTable(t)
	host := hostedCreate(t, x, "classical", "France")
	x.snap(t, x.b, "/join", hostedJoinInput(host.Code, "Germany"))
	x.snap(t, x.c, "/join", hostedJoinInput(host.Code, "England"))
	d := key()
	x.snap(t, d, "/join", hostedJoinInput(host.Code, "Italy"))
	pair := host.ID + "_1_3"
	path := "/games/" + pair + "/chat"
	x.request(t, x.a, path, "", 404)
	x.request(t, x.c, path+"/key", testChatKeyA, 404)
	for _, id := range []string{host.ID, host.ID + "_1_4", host.ID + "_01_3", host.ID + "_3_1", host.ID + "_1_1"} {
		x.request(t, x.b, "/games/"+id+"/chat", "", 404)
	}
	x.request(t, x.b, path+"/key", testChatKeyA, 200)
	x.request(t, d, path+"/key", testChatKeyB, 200)
	x.request(t, d, path, chatSend(2, testChatBody), 200)
	restartHosted(t, x)
	actual := fetchChat[chatPage](t, x, x.b, path, "", 200)
	if actual.Room != pair || actual.Seat != 0 || len(actual.Messages) != 1 ||
		actual.Messages[0].Seat != 1 || actual.Messages[0].Body != testChatBody {
		t.Fatal("private pair state corrupted")
	}
	other := fetchChat[chatPage](t, x, x.b, "/games/"+host.ID+"_0_1/chat", "", 200)
	if other.Room != host.ID+"_0_1" || other.Seat != 1 || other.Keys != [2]string{} || len(other.Messages) != 0 {
		t.Fatal("another pair leaked chat data")
	}
	if f, err := os.Stat(filepath.Join(x.dir, "chat", pair+".json")); err != nil || f.Mode().Perm() != 0600 {
		t.Fatal("pair was not persisted privately")
	}
}

func TestHostedExpandedValidationAndLegacyPreview(t *testing.T) {
	x := newHostedTable(t)
	legacy := x.snap(t, x.a, "/games", createBody)
	p := hostedPreview(t, x, x.b, legacy.Code)
	if p.PhaseMinutes != 0 || p.Variant != "classical" || !reflect.DeepEqual(p.Available, []string{"Germany"}) {
		t.Fatal("legacy preview changed")
	}
	snap := x.request(t, x.a, "/games", "", 200)
	if !bytes.Contains(snap, []byte(`"canExpand":true`)) {
		t.Fatal("hosted capability missing")
	}
	for _, malformed := range []string{
		hostedCreateInput(newRequestID(), "pure", "France", 1),
		hostedCreateInput(newRequestID(), "classical", "NATO", 1),
		hostedCreateInput(newRequestID(), "classical", "France", 2),
		fmt.Sprintf(`{"requestId":%q,"phaseMinutes":null,"nation":null,"variant":null}`, newRequestID()),
		fmt.Sprintf(`{"requestId":%q,"variant":"classical"}`, newRequestID()),
	} {
		x.request(t, x.a, "/games", malformed, 400)
	}
	x.now = x.now.Add(time.Minute)
	x.request(t, x.b, "/preview", invite(legacy), 404)

	private := newTable(t)
	private.request(t, private.a, "/games", hostedCreateInput(newRequestID(), "classical", "France", 1), 400)
	private.request(t, private.b, "/preview", invite(legacy), 404)
}

func TestHostedExpandedRoomQuotasAndPermissions(t *testing.T) {
	x := newHostedTable(t)
	for n := range hostedOpenRoomLimit {
		if n == 8 {
			x.now = x.now.Add(time.Hour)
		}
		tok := make([]byte, 32)
		tok[0] = byte(n + 1)
		token := hex.EncodeToString(tok)
		v := x.snap(t, token, "/games", hostedCreateInput(newRequestID(), "classical", "France", 1))
		info, err := os.Stat(filepath.Join(x.dir, v.ID+".json"))
		if err != nil || info.Mode().Perm() != 0600 {
			t.Fatal("room file permissions")
		}
		if n+1 < hostedOpenRoomLimit {
			x.snap(t, token, "/games/"+v.ID+"/start", "{}")
		}
	}
	x.now = x.now.Add(time.Minute - time.Second)
	x.s.hosted.createWindow = hostedRateWindow{}
	x.request(t, key(), "/games", hostedCreateInput(newRequestID(), "classical", "France", 1), 409)
	x.now = x.now.Add(time.Second)
	x.snap(t, key(), "/games", hostedCreateInput(newRequestID(), "classical", "France", 1))
}

func TestHumanIsNeverBotEvenAcrossEmptyPhases(t *testing.T) {
	for _, expanded := range []bool{false, true} {
		t.Run(fmt.Sprint(expanded), func(t *testing.T) {
			x := newHostedTable(t)
			var path string
			if expanded {
				v := hostedCreate(t, x, "classical", "France")
				path = "/games/" + v.ID
				x.snap(t, x.b, "/join", hostedJoinInput(v.Code, "Germany"))
			} else {
				path = x.start(t)
			}
			r := x.s.rooms[filepath.Base(path)]
			// Two humans have no retreats and the next Movement is theirs to order.
			r.Save.Phase = game.PhaseView{Year: 1901, Season: "Spring", Type: "Retreat"}
			r.Save.PendingOrders = map[string][][]string{}
			if err := x.s.commit(r); err != nil {
				t.Fatal(err)
			}
			restartHosted(t, x)
			x.now = x.now.Add(time.Minute)
			v := x.snap(t, x.a, path, "")
			if v.Step == 1 || v.Last == nil || v.State.Phase.Type != "Movement" || len(v.Legal.Tree) == 0 {
				t.Fatal("empty retreat did not yield to the next human decision")
			}
			for _, phase := range v.Last.Phases {
				for _, n := range []string{"France", "Germany"} {
					if _, isBot := phase.BotThinkMs[n]; isBot {
						t.Fatal("human was delegated across an empty phase")
					}
				}
			}
		})
	}
}

func TestHostedAutomaticPhaseBudgetAndLateHuman(t *testing.T) {
	x := newHostedTable(t)
	host := hostedCreate(t, x, "classical", "France")
	path := "/games/" + host.ID
	x.snap(t, x.a, path+"/start", "{}")
	r := x.s.rooms[host.ID]
	for p, unit := range r.Save.Units {
		if unit.Nation == "France" {
			delete(r.Save.Units, p)
		}
	}
	for p, n := range r.Save.SupplyCenters {
		if n == "France" {
			delete(r.Save.SupplyCenters, p)
		}
	}
	if err := x.s.commit(r); err != nil {
		t.Fatal(err)
	}
	restartHosted(t, x)
	x.now = x.now.Add(time.Minute)
	advanced := x.snap(t, x.a, path, "")
	if advanced.Last == nil || len(advanced.Last.Phases) != maxPhasesPerResolution ||
		advanced.Deadline != x.now.Add(autoPause).UnixMilli() {
		t.Fatal("bot-only transition did not yield after bounded work")
	}
	if !x.s.rooms[host.ID].Automatic {
		t.Fatal("bot-only retry did not persist")
	}
	restartHosted(t, x)
	newGuest := x.snap(t, x.b, "/join", hostedJoinInput(host.Code, "Germany"))
	if newGuest.Step != advanced.Step {
		t.Fatal("late join advanced the game ahead of its deadline")
	}
	if len(newGuest.Legal.Tree) > 0 &&
		(x.s.rooms[host.ID].Automatic || newGuest.Deadline != x.now.Add(time.Minute).UnixMilli()) {
		t.Fatal("bot-only continuation skipped a new player's decision")
	}
	if len(newGuest.Legal.Tree) == 0 && newGuest.Deadline != advanced.Deadline {
		t.Fatal("join without a decision altered the bot-only deadline")
	}
}

func TestHostedExpandedDeadNationUnavailableAndQuotaSurvivesRestart(t *testing.T) {
	x := newHostedTable(t)
	host := hostedCreate(t, x, "classical", "France")
	x.snap(t, x.a, "/games/"+host.ID+"/start", "{}")
	r := x.s.rooms[host.ID]
	for p, u := range r.Save.Units {
		if u.Nation == "Italy" {
			delete(r.Save.Units, p)
		}
	}
	for p, n := range r.Save.SupplyCenters {
		if n == "Italy" {
			delete(r.Save.SupplyCenters, p)
		}
	}
	if err := x.s.commit(r); err != nil {
		t.Fatal(err)
	}
	restartHosted(t, x)
	p := hostedPreview(t, x, x.b, host.Code)
	for _, name := range p.Available {
		if name == "Italy" {
			t.Fatal("dead nation appeared as joinable")
		}
	}
	x.request(t, x.b, "/join", hostedJoinInput(host.Code, "Italy"), 409)
	x.snap(t, x.b, "/join", hostedJoinInput(host.Code, "Germany"))
	for i := 0; i < hostedSavedRoomLimit-1; i++ {
		in := fmt.Sprintf("%032x", i+1)
		x.s.rooms[in] = room{Cancelled: true}
		x.s.roomBytes[in] = 100
	}
	if x.s.canAddRoom(x.now.UnixMilli()) {
		t.Fatal("archive count failed to stop new rooms")
	}
}

func TestHostedRoomFileFailureKeepsOldSeat(t *testing.T) {
	x := newHostedTable(t)
	host := hostedCreate(t, x, "classical", "France")
	roomFile := filepath.Join(x.dir, host.ID+".json")
	backup := filepath.Join(x.dir, host.ID+".bak")
	if err := os.Rename(roomFile, backup); err != nil {
		t.Fatal(err)
	}
	if err := os.Mkdir(roomFile, 0700); err != nil {
		t.Fatal(err)
	}
	x.request(t, x.b, "/join", hostedJoinInput(host.Code, "Germany"), 500)
	view := x.snap(t, x.a, "/games/"+host.ID, "")
	if !reflect.DeepEqual(view.People, []string{"France"}) || view.Status != "waiting" {
		t.Fatal("failed write mutated the published room")
	}
	if err := os.Remove(roomFile); err != nil {
		t.Fatal(err)
	}
	if err := os.Rename(backup, roomFile); err != nil {
		t.Fatal(err)
	}
	restartHosted(t, x)
	view = x.snap(t, x.b, "/join", hostedJoinInput(host.Code, "Germany"))
	if !reflect.DeepEqual(view.People, []string{"France", "Germany"}) {
		t.Fatal("seat could not be claimed after fixing the disk error")
	}
}
