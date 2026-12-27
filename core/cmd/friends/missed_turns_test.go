package main

import (
	"encoding/json"
	"fmt"
	"slices"
	"testing"
	"time"

	"github.com/zond/godip"
)

func TestMissedTurnThresholdsAllTimers(t *testing.T) {
	for _, tc := range []struct {
		minutes int
		limit   int
	}{
		{1, 3},
		{5, 3},
		{60, 2},
		{720, 2},
		{1440, 2},
	} {
		t.Run(fmt.Sprint(tc.minutes), func(t *testing.T) {
			x, path, _ := privateTable(t, tc.minutes)
			v := x.snap(t, x.a, path+"/start", "{}")
			if v.Table.Limit != tc.limit {
				t.Fatalf("limit = %d, want %d", v.Table.Limit, tc.limit)
			}
			for n := 1; n <= tc.limit; n++ {
				v = edgeExpireMissed(t, x, path, v)
				if v.Table.Missed != n {
					t.Fatalf("miss %d: got Missed=%d", n, v.Table.Missed)
				}
				if n < tc.limit {
					if v.Table.Paused != "" || len(v.Table.Bots) != 0 || len(v.Table.Active) != 3 {
						t.Fatalf("miss %d substituted early: %+v", n, v.Table)
					}
					continue
				}
				if v.Table.Paused != "" || !slices.Equal(v.Table.Bots, []string{"France"}) ||
					len(v.Table.Active) != 2 || !slices.Contains(v.Table.Active, "Germany") || !slices.Contains(v.Table.Active, "Austria") {
					t.Fatalf("miss %d did not substitute only France: %+v", n, v.Table)
				}
			}
			x.request(t, x.a, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step), 409)
			restartHosted(t, x)
			if again := x.snap(t, x.b, path, ""); again.Step != v.Step || again.Deadline != v.Deadline || !slices.Equal(again.Table.Bots, []string{"France"}) {
				t.Fatalf("bot substitution did not persist across restart: %+v", again.Table)
			}
		})
	}
}

func TestMissedTurnRetreatAndAdjustmentDoNotCount(t *testing.T) {
	for _, tc := range []struct {
		minutes int
		limit   int
	}{
		{5, 3},
		{60, 2},
	} {
		for _, phaseType := range []godip.PhaseType{godip.Retreat, godip.Adjustment} {
			t.Run(fmt.Sprintf("%dm/%s", tc.minutes, phaseType), func(t *testing.T) {
				cfg := &expandConfig{variant: classical, nation: godip.France, minutes: tc.minutes, inviteOnly: true}
				var p1, p2 fingerprint
				p1[0], p2[0] = 1, 2
				r, err := newRoom(p1, "req-1", 1000, time.Duration(tc.minutes)*time.Minute, time.Hour, cfg)
				if err != nil {
					t.Fatalf("newRoom: %v", err)
				}
				r.addSeat(expandedSeat{Player: p2, Nation: godip.Germany})
				r.start(1000)
				g, err := r.restoreGame()
				if err != nil {
					t.Fatalf("restoreGame: %v", err)
				}
				// Place all active humans one miss away from bot substitution.
				r.editInvite()
				for i := range r.Invite.Seats {
					r.Invite.Seats[i].Missed = tc.limit - 1
				}
				r.Save.Phase.Type = string(phaseType)

				paused := r.missedDeadline(g)
				if paused || r.Invite.Paused != "" {
					t.Fatalf("%s deadline paused game: paused=%v invite=%+v", phaseType, paused, r.Invite)
				}
				for i, seat := range r.Invite.Seats {
					if seat.Missed != tc.limit-1 || seat.Bot {
						t.Fatalf("%s deadline modified seat %d: %+v (want Missed=%d, Bot=false)",
							phaseType, i, seat, tc.limit-1)
					}
				}
			})
		}
	}
}

func TestMissedTurnConfirmedHoldResetsMissed(t *testing.T) {
	t.Run("empty_order_list", func(t *testing.T) {
		x, path, _ := privateTable(t, 60)
		v := x.snap(t, x.a, path+"/start", "{}")
		// Miss 1st Movement turn.
		v = edgeExpireMissed(t, x, path, v)
		if v.Table.Missed != 1 {
			t.Fatalf("expected 1 miss, got %d", v.Table.Missed)
		}
		// Submit confirmed empty hold on 2nd Movement turn -> resets Missed to 0.
		v = x.snap(t, x.a, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step))
		if v.Table.Missed != 0 {
			t.Fatalf("empty hold did not reset Missed to 0: got %d", v.Table.Missed)
		}
		// Finish the 2nd turn by submitting empty orders for Germany and Austria.
		x.snap(t, x.b, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step))
		v = x.snap(t, x.c, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step))
		// Miss the 3rd Movement turn -> Missed should be 1 (not 2 / bot substitution).
		v = edgeExpireMissed(t, x, path, v)
		if v.Table.Missed != 1 || v.Table.Paused != "" || slices.Contains(v.Table.Bots, "France") || !slices.Contains(v.Table.Active, "France") {
			t.Fatalf("France should remain active with Missed=1 after reset+1 miss: %+v", v.Table)
		}
	})

	t.Run("explicit_hold", func(t *testing.T) {
		x, path, _ := privateTable(t, 5)
		v := x.snap(t, x.a, path+"/start", "{}")
		// Accumulate 2 misses (one short of the 3-miss threshold for 5m timer).
		v = edgeExpireMissed(t, x, path, v)
		v = edgeExpireMissed(t, x, path, v)
		if v.Table.Missed != 2 || slices.Contains(v.Table.Bots, "France") {
			t.Fatalf("expected France at Missed=2 and still active: %+v", v.Table)
		}
		for n := 0; n < 4 && v.State.Phase.Type != "Movement"; n++ {
			before := v.Table.Missed
			x.now = time.UnixMilli(v.Deadline)
			v = x.snap(t, x.a, path, "")
			if v.Table.Missed != before {
				t.Fatalf("non-movement phase %q changed Missed: got %d, want %d", v.State.Phase.Type, v.Table.Missed, before)
			}
		}
		if v.State.Phase.Type != "Movement" {
			t.Fatalf("expected Movement phase, got %q", v.State.Phase.Type)
		}
		raw, err := json.Marshal(v.Legal.Tree)
		if err != nil {
			t.Fatalf("marshal legal tree: %v", err)
		}
		var tree map[string]map[string]any
		if err := json.Unmarshal(raw, &tree); err != nil {
			t.Fatalf("unmarshal legal tree: %v", err)
		}
		var hold []string
		for prov, opts := range tree {
			if _, ok := opts["Hold"]; ok {
				hold = []string{prov, "Hold"}
				break
			}
		}
		if len(hold) == 0 {
			t.Fatalf("no legal Hold order found in Movement phase %s", raw)
		}
		v = x.snap(t, x.a, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[[%q,%q]]}`, v.Step, hold[0], hold[1]))
		if v.Table.Missed != 0 {
			t.Fatalf("explicit Hold did not reset Missed to 0: got %d", v.Table.Missed)
		}
		// Finish the turn so France is eligible to miss the next Movement turn.
		x.snap(t, x.b, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step))
		v = x.snap(t, x.c, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step))
		// One more miss after reset should put France at 1, not 3 (bot).
		v = edgeExpireMissed(t, x, path, v)
		if v.Table.Missed != 1 || v.Table.Paused != "" || slices.Contains(v.Table.Bots, "France") || !slices.Contains(v.Table.Active, "France") {
			t.Fatalf("France should remain active with Missed=1 after explicit Hold reset+1 miss: %+v", v.Table)
		}
	})
}
