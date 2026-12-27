package main

import (
	"encoding/json"
	"fmt"
	"reflect"
	"slices"
	"strings"
	"testing"
	"time"

	"greatpowers/core/internal/game"
)

// Play a two-seat scenario through hosted HTTPS from the normal starting board.
func TestQ23InvitationDuelToVictory(t *testing.T) {
	x := newHostedTable(t)
	create := hostedCreateInput(newRequestID(), "classical-fva", "France", 5)
	create = strings.TrimSuffix(create, "}") + `,"inviteOnly":true}`
	host := x.snap(t, x.a, "/games", create)
	path := "/games/" + host.ID
	preview := hostedPreview(t, x, x.b, host.Code)
	if !preview.InviteOnly || preview.Variant != "classical-fva" || preview.RoomID != host.ID ||
		!reflect.DeepEqual(preview.Available, []string{"Austria"}) {
		t.Fatal("unexpected invitation preview")
	}
	join := x.snap(t, x.b, "/join", tableJoinInput(host.Code, "Austria"))
	if join.ID != host.ID || join.Status != "waiting" || join.Deadline != 0 {
		t.Fatal("guest did not join the waiting game")
	}
	v := x.snap(t, x.a, path+"/start", "{}")
	if v.Status != "running" || v.Step != 1 || v.Table == nil || len(v.Table.Computer) != 0 ||
		len(v.Table.Active) != 2 || v.InviteCode != "" {
		t.Fatal("expected a running two-seat duel without bots")
	}
	x.request(t, x.c, "/join", tableJoinInput(host.Code, "Austria"), 404)

	type turn struct {
		year          int
		season, phase string
		france        string
		austria       string
	}
	turns := []turn{
		{1901, "Spring", "Movement", "bre Move mid;mar Move spa;par Move bur", "tri Move alb;bud Move ser;vie Move gal"},
		{1901, "Fall", "Movement", "mid Move por;bur Move bel", "alb Move gre;ser Move bul;gal Move war"},
		{1901, "Fall", "Adjustment", "bre Build Fleet;par Build Army", "tri Build Fleet;bud Build Army;vie Build Army"},
		{1902, "Spring", "Movement", "por Move mid;spa Move mar;bel Move hol;bre Move eng;par Move bur", "gre Move aeg;bul Move con;war Move ukr;vie Move boh;bud Move ser"},
		{1902, "Fall", "Movement", "mid Move iri;mar Move pie;eng Move lon;bur Move mun", "aeg Move smy;ukr Move sev;boh Move sil;tri Move adr"},
		{1902, "Fall", "Adjustment", "mar Build Army", "vie Build Army;bud Build Army"},
		{1903, "Spring", "Movement", "iri Move lvp;lon Move nth;hol Move kie;mun Move ber;pie Move ven;mar Move pie", "sil Move ber;adr Move ion;vie Move tyr;bud Move rum"},
		{1903, "Fall", "Movement", "nth Move edi;kie Move den;mun Move ber;ven Move rom", "sil Move pru;ion Move tun;tyr Move tri;con Move ank"},
		{1903, "Fall", "Adjustment", "", ""},
		{1904, "Spring", "Movement", "den Move swe;edi Move nth;rom Move nap;pie Move ven", "pru Move ber;tri Move tyr"},
		{1904, "Fall", "Movement", "nth Move nwy", "tyr Move vie"},
	}

	lastOrders := ""
	for _, turn := range turns {
		phase := v.State.Phase
		if v.Status != "running" || phase.Year != turn.year || phase.Season != turn.season || phase.Type != turn.phase {
			t.Fatalf("step %d: got %v (%s), want %d %s %s", v.Step, phase, v.Status, turn.year, turn.season, turn.phase)
		}
		step := v.Step
		for _, seat := range []struct {
			token, nation, orders string
		}{{x.a, "France", turn.france}, {x.b, "Austria", turn.austria}} {
			client := x.snap(t, seat.token, path, "")
			if client.Step != step || client.State.Human != seat.nation {
				t.Fatalf("step %d: incorrect view for %s", step, seat.nation)
			}
			if client.Ready {
				if seat.orders != "" {
					t.Fatalf("step %d: %s has scripted orders without a decision", step, seat.nation)
				}
				continue
			}
			lastOrders = q23FinishOrders(t, step, seat.orders)
			reply := x.request(t, seat.token, path+"/orders", lastOrders, 200)
			var accepted snapshot
			if !decode(reply, &accepted) || accepted.ID != host.ID {
				t.Fatalf("step %d: %s orders %s: %s", step, seat.nation, lastOrders, reply)
			}
			v = accepted
			if v.Step > step || v.Status == "finished" {
				break
			}
		}
		if v.Last == nil || v.Step <= step {
			t.Fatalf("step %d: orders did not resolve", step)
		}
		if phase.Year == 1903 && phase.Season == "Spring" {
			bounces := v.Last.Phases[0].Bounces
			if !slices.ContainsFunc(bounces, func(bounce game.BounceView) bool {
				return bounce.Province == "ber" && len(bounce.Nations) == 2 &&
					slices.Contains(bounce.Nations, "France") && slices.Contains(bounce.Nations, "Austria")
			}) {
				t.Fatalf("Berlin standoff absent: %v", bounces)
			}
		}
		t.Logf("%d %s %s adjudicated: France %d, Austria %d centres; %s",
			phase.Year, phase.Season, phase.Type, v.State.SCCounts["France"], v.State.SCCounts["Austria"], v.Status)
	}

	checkFinal := func(client snapshot, nation string) {
		t.Helper()
		if client.ID != v.ID || client.Step != v.Step || client.State.Human != nation ||
			client.Status != "finished" || client.Deadline != 0 || !client.State.Finished ||
			client.State.Draw || client.State.Winner != "France" || client.State.SCCounts["France"] != 18 ||
			!reflect.DeepEqual(client.State.Units, v.State.Units) ||
			!reflect.DeepEqual(client.State.SupplyCenters, v.State.SupplyCenters) ||
			client.Last == nil || !reflect.DeepEqual(client.Last.Phases, v.Last.Phases) {
			t.Fatalf("unexpected terminal view for %s: step=%d status=%s winner=%s counts=%v",
				nation, client.Step, client.Status, client.State.Winner, client.State.SCCounts)
		}
	}
	for run := range 2 {
		if run == 1 {
			x.now = x.now.Add(6 * time.Minute)
			restartHosted(t, x)
		}
		checkFinal(x.snap(t, x.a, path, ""), "France")
		checkFinal(x.snap(t, x.b, path, ""), "Austria")
	}
	checkFinal(x.snap(t, x.b, path+"/orders", lastOrders), "Austria")
	x.request(t, x.a, path+"/orders", q23FinishOrders(t, v.Step, ""), 409)
	checkFinal(x.snap(t, x.a, path, ""), "France")
}

func q23FinishOrders(t *testing.T, step int, script string) string {
	t.Helper()
	orders := [][]string{}
	if script != "" {
		for _, order := range strings.Split(script, ";") {
			orders = append(orders, strings.Fields(order))
		}
	}
	body, err := json.Marshal(orders)
	if err != nil {
		t.Fatal(err)
	}
	return fmt.Sprintf(`{"step":%d,"orders":%s}`, step, body)
}
