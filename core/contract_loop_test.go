package core_test

import (
	"strings"
	"testing"
)

var classicalSCs = map[string]bool{}

func init() {
	for _, p := range strings.Fields("ank bel ber bre bud bul con den edi gre hol kie lon lvp mar mos mun nap nwy par por rom rum ser sev smy spa stp swe tri tun ven vie war") {
		classicalSCs[p] = true
	}
}

func isSea(p string) bool {
	for _, s := range classicalSeas {
		if s == p {
			return true
		}
	}
	return false
}

func countUnits(st map[string]any) int {
	return len(list(st["units"])) + len(list(st["dislodged"]))
}

// checkControl is VAL-CORE-028 (d)–(g) on one state.
func checkControl(t *testing.T, st map[string]any) {
	t.Helper()
	control := st["control"].(map[string]any)
	scs := st["supplyCenters"].(map[string]any)
	for u := range unitSet(st["units"]) {
		p := base(u.Province)
		if !classicalSCs[p] && !isSea(p) && control[p] != u.Nation {
			t.Fatalf("%s: unit %v but control[%s] = %v", phaseStr(st["phase"]), u, p, control[p])
		}
	}
	for p, n := range scs {
		if control[p] != n {
			t.Fatalf("%s: control[%s] = %v, SC owner %v", phaseStr(st["phase"]), p, control[p], n)
		}
	}
	for p, n := range control {
		if isSea(p) || n == "" {
			t.Fatalf("%s: control[%s] = %q", phaseStr(st["phase"]), p, n)
		}
	}
	for p, n := range scs {
		if n == "" {
			t.Fatalf("supplyCenters[%s] is empty", p)
		}
	}
}

type humanSeed struct {
	human string
	seed  int
}

// loopCases are every nation with seeds 1–5, plus games where random bots dislodge the
// passive human (Retreat stops are rare against a human who only holds).
func loopCases() []humanSeed {
	var res []humanSeed
	for _, n := range classicalNations {
		for seed := 1; seed <= 5; seed++ {
			res = append(res, humanSeed{n, seed})
		}
	}
	return append(res, humanSeed{"Austria", 9}, humanSeed{"Italy", 23}, humanSeed{"Germany", 39})
}

// Loop L per case checking VAL-CORE-018, 022 part 2, 024, 027, 028 part 2 and that the
// reports replay into the returned state. Adjustment stops are covered by the crafted saves
// of TestBuildsCappedAtBalance and TestDisbandsCappedAtRequired.
func TestLoopInvariantsPerNation(t *testing.T) {
	retreatStops, adjustStops, dislodgements, disbands, noRetreatDisbands := 0, 0, 0, 0, 0
	for _, c := range loopCases() {
		human, seed := c.human, c.seed
		{
			id, st := newGame(t, gameCfg(seed, human))
			steps := loopL(t, id, st, func(st map[string]any) {
				tree := legalTree(t, id, human)
				if len(tree) == 0 {
					t.Fatalf("%s %s: stop with an empty tree", human, phaseStr(st["phase"]))
				}
				_, _, typ := phaseOf(st["phase"])
				if typ == "Movement" {
					checkControl(t, st)
					return
				}
				if typ == "Retreat" {
					retreatStops++
					for u := range unitSet(st["dislodged"]) {
						if u.Nation == human {
							if _, ok := tree[u.Province]; !ok {
								t.Fatalf("dislodged %v is not a root of %v", u, keys(tree))
							}
						}
					}
				} else {
					adjustStops++
				}
				for _, p := range treePaths(tree) {
					if r := submit(t, id, human, [][]string{p}); r["accepted"].(float64) != 1 {
						t.Fatalf("%s %s: path %v rejected: %v", human, phaseStr(st["phase"]), p, r)
					}
				}
				submit(t, id, human, nil)
			})
			for _, s := range steps {
				checkReplay(t, s)
				delta := 0
				for _, r := range s.phases {
					rep := r.(map[string]any)
					delta += len(list(rep["built"])) - len(list(rep["disbanded"]))
					disbands += len(list(rep["disbanded"]))
				}
				if got := countUnits(s.after) - countUnits(s.before); got != delta {
					t.Fatalf("%s %s: unit count changed by %d, reports say %d", human, phaseStr(s.before["phase"]), got, delta)
				}
				if _, _, typ := phaseOf(s.before["phase"]); typ != "Movement" {
					continue
				}
				first := s.phases[0].(map[string]any)
				before := unitSet(s.before["units"])
				key := func(d map[string]any) string {
					return d["province"].(string) + " " + d["nation"].(string) + " " + d["type"].(string)
				}
				// A Movement report's disbanded units are the dislodged units with no retreat: they
				// are in dislodged too (with the attacker), but not in the next State.
				noRetreat := map[string]bool{}
				for _, x := range list(first["disbanded"]) {
					noRetreat[key(x.(map[string]any))] = true
				}
				movedFrom := map[string]string{}
				for _, x := range list(first["moves"]) {
					m := x.(map[string]any)
					movedFrom[base(m["to"].(string))] = base(m["from"].(string))
				}
				by := map[string]string{}
				for _, x := range list(first["dislodged"]) {
					d := x.(map[string]any)
					dislodgements++
					if !before[unitKey{d["province"].(string), d["nation"].(string), d["type"].(string)}] {
						t.Fatalf("dislodged %v was not a unit before", d)
					}
					if a := movedFrom[base(d["province"].(string))]; a == "" || d["by"] != a {
						t.Fatalf("dislodged %v: by is not the source of the move into it (%q)", d, a)
					}
					by[key(d)] = d["by"].(string)
				}
				for k := range noRetreat {
					if _, ok := by[k]; !ok {
						t.Fatalf("%s: disbanded %s is not in dislodged %v", phaseStr(first["phase"]), k, first["dislodged"])
					}
					noRetreatDisbands++
				}
				if _, _, typ := phaseOf(s.after["phase"]); typ == "Retreat" {
					want := map[string]bool{}
					for k := range by {
						if !noRetreat[k] {
							want[k] = true
						}
					}
					got := map[string]bool{}
					for _, x := range list(s.after["dislodged"]) {
						d := x.(map[string]any)
						got[key(d)] = true
						// godip records no attacker for a convoyed one (it does not block the retreat).
						if a := d["attackerFrom"].(string); a != "" && a != by[key(d)] {
							t.Fatalf("state.dislodged %v: attackerFrom != report by %q", d, by[key(d)])
						}
					}
					if toJSON(t, want) != toJSON(t, got) {
						t.Fatalf("state.dislodged %v != report dislodged without disbanded %v", got, want)
					}
				}
			}
		}
	}
	if retreatStops == 0 || dislodgements == 0 || disbands == 0 {
		t.Fatalf("coverage: retreat stops %d, adjustment stops %d, dislodgements %d, disbands %d, no-retreat disbands %d",
			retreatStops, adjustStops, dislodgements, disbands, noRetreatDisbands)
	}
	t.Logf("retreat stops %d, adjustment stops %d, dislodgements %d (no retreat %d), disbands %d",
		retreatStops, adjustStops, dislodgements, noRetreatDisbands, disbands)
}

// VAL-CORE-035
func TestRandomBotPlaysEveryPhaseType(t *testing.T) {
	retreatOrders, builds, disbands := 0, 0, 0
	for seed := 1; seed <= 20; seed++ {
		id, st := newGame(t, gameCfg(seed, ""))
		for _, s := range loopL(t, id, st, nil) {
			checkReplay(t, s)
			for _, r := range s.phases {
				rep := r.(map[string]any)
				_, _, typ := phaseOf(rep["phase"])
				for _, o := range list(rep["orders"]) {
					if o.(map[string]any)["result"] == "invalid" {
						t.Fatalf("seed %d %s: invalid order %v", seed, phaseStr(rep["phase"]), o)
					}
				}
				switch typ {
				case "Retreat":
					retreatOrders += len(list(rep["orders"]))
				case "Adjustment":
					builds += len(list(rep["built"]))
					disbands += len(list(rep["disbanded"]))
					if phaseStr(rep["phase"]) != phaseStr(s.before["phase"]) {
						continue
					}
					per := map[string]int{}
					for _, b := range list(rep["built"]) {
						per[b.(map[string]any)["nation"].(string)]++
					}
					adj := s.before["adjustments"].(map[string]any)
					for n, c := range per {
						if float64(c) > adj[n].(float64) {
							t.Fatalf("seed %d: %s built %d with balance %v", seed, n, c, adj[n])
						}
					}
				}
			}
		}
	}
	if retreatOrders == 0 || builds == 0 || disbands == 0 {
		t.Fatalf("retreat orders %d, builds %d, disbands %d", retreatOrders, builds, disbands)
	}
}

// VAL-CORE-042
func TestAdvanceWithoutHumanResolvesOnePhase(t *testing.T) {
	multi := 0
	for seed := 1; seed <= 5; seed++ {
		id, st := newGame(t, gameCfg(seed, ""))
		for _, s := range loopL(t, id, st, nil) {
			first := s.phases[0].(map[string]any)
			if phaseStr(first["phase"]) != phaseStr(s.before["phase"]) || len(list(first["orders"])) == 0 {
				t.Fatalf("seed %d: first report %s with %d orders at %s", seed, phaseStr(first["phase"]), len(list(first["orders"])), phaseStr(s.before["phase"]))
			}
			for _, r := range s.phases[1:] {
				rep := r.(map[string]any)
				_, _, typ := phaseOf(rep["phase"])
				if typ == "Movement" || len(list(rep["orders"])) != 0 {
					t.Fatalf("seed %d: extra report %s with %d orders", seed, phaseStr(rep["phase"]), len(list(rep["orders"])))
				}
			}
			if len(s.phases) > 1 {
				multi++
			}
			if !s.after["finished"].(bool) {
				any := false
				for _, n := range classicalNations {
					any = any || len(legalTree(t, id, n)) > 0
				}
				if !any {
					t.Fatalf("seed %d: stopped at %s where nobody acts", seed, phaseStr(s.after["phase"]))
				}
			}
		}
	}
	if multi == 0 {
		t.Fatal("no Advance call returned more than one report")
	}
}

func checkFinishedForever(t *testing.T, id string) {
	t.Helper()
	before := mustCall(t, "State", id)
	_, err := calls["Advance"](id)
	if err == nil || err.Error() != "finished: "+id {
		t.Fatalf("Advance on finished game: %v", err)
	}
	if after := mustCall(t, "State", id); after != before {
		t.Fatal("State changed after a refused Advance")
	}
}

// VAL-CORE-041 (a)–(d)
func TestGameEnd(t *testing.T) {
	t.Run("solo", func(t *testing.T) {
		id, _ := crafted(t, func(s map[string]any) {
			s["phase"] = phaseObj(1901, "Fall", "Movement")
			s["units"] = map[string]any{"ukr": unit("England", "Army"), "lon": unit("England", "Fleet"), "por": unit("France", "Army")}
			scs := map[string]any{}
			n := 0
			for _, p := range keys(func() map[string]any {
				m := map[string]any{}
				for p := range classicalSCs {
					m[p] = true
				}
				return m
			}()) {
				if p == "rum" {
					continue
				}
				if n < 17 {
					scs[p] = "England"
				} else {
					scs[p] = "France"
				}
				n++
			}
			s["supplyCenters"] = scs
		})
		submit(t, id, "England", [][]string{{"ukr", "Move", "rum"}})
		st := callObj(t, "Advance", id)["state"].(map[string]any)
		if !st["finished"].(bool) || st["winner"] != "England" || st["draw"].(bool) {
			t.Fatalf("finished %v winner %v draw %v", st["finished"], st["winner"], st["draw"])
		}
		checkFinishedForever(t, id)
	})
	t.Run("year cap", func(t *testing.T) {
		id, st := newGame(t, gameCfg(1, ""))
		save := callObj(t, "Save", id)
		save["phase"] = phaseObj(1931, "Fall", "Movement")
		res := callObj(t, "Load", toJSON(t, save))
		id = res["gameId"].(string)
		st = res["state"].(map[string]any)
		for i := 0; i < 3 && !st["finished"].(bool); i++ {
			adv := callObj(t, "Advance", id)
			for _, r := range list(adv["phases"]) {
				if y, _, _ := phaseOf(r.(map[string]any)["phase"]); y > 1931 {
					t.Fatalf("reported %s", phaseStr(r.(map[string]any)["phase"]))
				}
			}
			st = adv["state"].(map[string]any)
		}
		if !st["finished"].(bool) || !st["draw"].(bool) || st["winner"] != "" {
			t.Fatalf("finished %v draw %v winner %v", st["finished"], st["draw"], st["winner"])
		}
		checkFinishedForever(t, id)
	})
	t.Run("human eliminated", func(t *testing.T) {
		id, _ := crafted(t, func(s map[string]any) {
			s["phase"] = phaseObj(1901, "Fall", "Adjustment")
			s["human"] = "Austria"
			delete(s["botLevels"].(map[string]any), "Austria")
			s["botLevels"].(map[string]any)["England"] = "random"
			units := s["units"].(map[string]any)
			delete(units, "vie")
			delete(units, "bud")
			delete(units, "tri")
			units["gal"] = unit("Austria", "Army")
			scs := s["supplyCenters"].(map[string]any)
			scs["vie"], scs["bud"], scs["tri"] = "Italy", "Italy", "Italy"
		})
		st := callObj(t, "Advance", id)["state"].(map[string]any)
		if got := nationUnits(st, "Austria"); len(got) != 0 {
			t.Fatalf("Austria units %v", got)
		}
		if !st["finished"].(bool) || st["winner"] != "" || st["draw"].(bool) {
			t.Fatalf("finished %v winner %v draw %v", st["finished"], st["winner"], st["draw"])
		}
		checkFinishedForever(t, id)
	})
}
