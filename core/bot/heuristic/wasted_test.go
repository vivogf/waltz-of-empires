package heuristic

import (
	"fmt"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/state"

	"greatpowers/core/variants"
)

// wastedOrders lists the orders of one nation's Movement order set that cannot work because
// of the set itself: an army move over water without a complete chain of own convoy orders,
// two own units swapping places without a convoy, a move into a province whose own unit
// stays, two own moves into one province, a support or convoy whose own supportee does not
// do the supported or convoyed thing. The check is independent of the planner's model.
func wastedOrders(t *topology, s *state.State, nat godip.Nation, tokens [][]string) []string {
	base := func(p string) int { return t.base[t.idx[godip.Province(p)]] }
	type order struct {
		tok  []string
		typ  string
		a, d int // move: dst in d; support/convoy: supportee a, target d (d == a: support hold)
	}
	own := map[int]order{}
	for _, tok := range tokens {
		o := order{tok: tok, typ: tok[1], a: -1, d: -1}
		switch tok[1] {
		case string(godip.Move):
			o.d = base(tok[2])
		case string(godip.Support), string(godip.Convoy):
			o.a, o.d = base(tok[2]), base(tok[3])
		}
		own[base(tok[0])] = o
	}
	units := map[int]godip.UnitType{}
	for p, u := range s.Units() {
		if u.Nation == nat {
			units[base(string(p))] = u.Type
		}
	}
	moving := func(b int) (int, bool) {
		if o, ok := own[b]; ok && o.typ == string(godip.Move) {
			return o.d, true
		}
		return -1, false
	}
	viaConvoy := func(src, dst int) bool { return units[src] == godip.Army && !t.armyCanReach(src, dst) }
	var res []string
	into := map[int]int{}
	for _, b := range sortedKeysInt(own) {
		if d, ok := moving(b); ok {
			into[d]++
		}
	}
	for _, b := range sortedKeysInt(own) {
		o := own[b]
		bad := ""
		switch o.typ {
		case string(godip.Move):
			switch d, other := o.d, own[o.d]; {
			case viaConvoy(b, d) && convoyChain(t, b, d, func(f int) bool {
				c, ok := own[f]
				return ok && c.typ == string(godip.Convoy) && c.a == b && c.d == d
			}) == nil:
				bad = "no convoy chain"
			case into[d] > 1:
				bad = "two own moves into one province"
			case units[d] != "" && other.typ != string(godip.Move):
				bad = "move into a staying own unit"
			case units[d] != "" && other.d == b && !viaConvoy(b, d) && !viaConvoy(d, b):
				bad = "own-unit swap"
			}
		case string(godip.Support):
			d, mv := moving(o.a)
			if (o.a == o.d && mv) || (o.a != o.d && (!mv || d != o.d)) {
				bad = "support does not match its own supportee"
			}
		case string(godip.Convoy):
			if d, mv := moving(o.a); !mv || d != o.d {
				bad = "convoy does not match its army"
			}
		}
		if bad != "" {
			res = append(res, fmt.Sprintf("%v (%s)", o.tok, bad))
		}
	}
	return res
}

// pinParams are the search's candidate parameters (core/bot/search).
var pinParams = Params{Noise: 0.08, Rounds: 6, Pin: 0.3, TopK: 3, Temp: 0.25}

// TestNoWastedOrders: in seeded normal bot-only games on classical, wwii, civilwar, hundred
// and atlanticcolonies the planner never plays an order that its own order set makes fail
// (a move with no convoy chain, an own-unit swap, a move into a staying own unit, a support
// or convoy whose supportee does something else), with the normal parameters and with the
// search's pinned candidates. Such orders used to tie with Hold in the value model (or beat
// it next to enemies) and survive hill climbing.
func TestNoWastedOrders(t *testing.T) {
	games := []struct {
		id    string
		seed  int64
		years int
	}{{"classical", 1, 15}, {"classical", 2, 15}, {"classical", 3, 15}, {"wwii", 1, 8}, {"wwii", 2, 8},
		{"civilwar", 1, 10}, {"hundred", 1, 40}, {"atlanticcolonies", 1, 6}}
	if testing.Short() {
		games = games[:1]
	}
	for _, gm := range games {
		e, _ := variants.Get(gm.id)
		v := e.Variant
		b := Normal(v.Parser)
		s, err := v.Start()
		if err != nil {
			t.Fatal(err)
		}
		top := newTopology(s.Graph())
		start := s.Phase().Year()
		decisions, wasted := 0, 0
		for s.Phase().Year() < start+gm.years {
			all := map[godip.Province]godip.Adjudicator{}
			for _, nat := range sortedNations(v) {
				tokens := b.Tokens(s, nat, rngFor(s, nat, b.Level, gm.seed))
				if s.Phase().Type() == godip.Movement && len(tokens) > 0 {
					decisions++
					if bad := wastedOrders(top, s, nat, tokens); len(bad) > 0 {
						wasted += len(bad)
						t.Errorf("%s seed %d %s %s: %v", gm.id, gm.seed, s.Phase(), nat, bad)
					}
					// The search's diverse candidates (pinned moves) obey the same rule.
					pinned := Bot{Parser: v.Parser, Level: "pin", P: pinParams}.Tokens(s, nat, rngFor(s, nat, "pin", gm.seed))
					if bad := wastedOrders(top, s, nat, pinned); len(bad) > 0 {
						wasted += len(bad)
						t.Errorf("%s seed %d %s %s pinned: %v", gm.id, gm.seed, s.Phase(), nat, bad)
					}
				}
				for _, tok := range tokens {
					if o, err := v.Parser.Parse(tok); err == nil {
						all[o.Targets()[0]] = o
					}
				}
			}
			s.SetOrders(all)
			if err := s.Next(); err != nil {
				t.Fatal(err)
			}
			if v.SoloWinner != nil && v.SoloWinner(s) != "" {
				break
			}
		}
		t.Logf("%s seed %d: %d Movement decisions, %d wasted orders", gm.id, gm.seed, decisions, wasted)
	}
}
