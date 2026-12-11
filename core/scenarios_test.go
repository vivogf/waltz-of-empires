package core_test

import (
	"os"
	"path/filepath"
	"reflect"
	"sort"
	"strings"
	"testing"
)

// Order-entry scenario saves (validation contract, "Order entry" area notes): crafted from a
// seed-1 classical NewGame with random bots. They are part of scenarioSpecs
// (contract_scenarios_test.go), which writes and checks them and their Android copies;
// TestScenarioDescriptions checks that every file matches its description.

func removeUnits(s map[string]any, provinces ...string) {
	units := s["units"].(map[string]any)
	for _, p := range provinces {
		if _, ok := units[p]; !ok {
			panic("no unit at " + p)
		}
		delete(units, p)
	}
}

func setUnits(s map[string]any, nation string, typed map[string]string) {
	units := s["units"].(map[string]any)
	for p, typ := range typed {
		units[p] = unit(nation, typ)
	}
}

var orderEntryScenarioSpecs = []scenarioSpec{
	{
		file:  "f-convoy.json",
		cfg:   gameCfg(1, "England"),
		about: "F-CONVOY: Spring 1901 Movement, England F nth, A yor, F lon; no other unit within 2 provinces of nth, yor, nwy",
		edit: func(t *testing.T, s map[string]any) {
			// Every unit within 2 provinces of nth, yor or nwy is removed (France bre, Germany kie, Russia stp and mos).
			removeUnits(s, "edi", "lvp", "lon", "bre", "kie", "stp/sc", "mos")
			setUnits(s, "England", map[string]string{"nth": "Fleet", "yor": "Army", "lon": "Fleet"})
		},
	},
	{
		file:  "f-coast.json",
		cfg:   gameCfg(1, "France"),
		about: "F-COAST: Spring 1901 Movement, France F mid (the contract's mao), A par; spa empty",
		edit: func(t *testing.T, s map[string]any) {
			removeUnits(s, "bre", "mar")
			setUnits(s, "France", map[string]string{"mid": "Fleet"})
		},
	},
	{
		file:  "f-retreat.json",
		cfg:   gameCfg(1, "England"),
		about: "F-RETREAT: Fall 1901 Retreat, English A hol dislodged by the German army from ruh (now in hol), German F hel; English F nth, F lon; bel and kie empty",
		edit: func(t *testing.T, s map[string]any) {
			s["phase"] = phaseObj(1901, "Fall", "Retreat")
			removeUnits(s, "edi", "lvp", "kie")
			setUnits(s, "England", map[string]string{"nth": "Fleet"})
			setUnits(s, "Germany", map[string]string{"hol": "Army", "hel": "Fleet"})
			s["dislodgeds"] = map[string]any{"hol": unit("England", "Army")}
			s["dislodgers"] = map[string]any{"ruh": "hol"}
		},
		// VAL-ANIM-001/011 (the order is not pending: the order-entry tests start without it).
		// The same Ready is the order-entry move retreat-bel (VAL-ORD-011).
		submit:     map[string][][]string{"England": {{"hol", "Move", "bel"}}},
		expect:     expectRetreat,
		expectMove: "retreat-bel",
		moves:      []scenarioMove{{key: "disband", orders: [][]string{{"hol", "Disband"}}}},
	},
	{
		file:  "f-build.json",
		cfg:   gameCfg(1, "Russia"),
		about: "F-BUILD: Fall 1901 Adjustment, Russia owns stp mos war sev swe rum, units A swe, F rum, A ukr, A lvn (balance +2); stp mos war sev empty",
		edit: func(t *testing.T, s map[string]any) {
			s["phase"] = phaseObj(1901, "Fall", "Adjustment")
			removeUnits(s, "stp/sc", "mos", "war", "sev")
			setUnits(s, "Russia", map[string]string{"swe": "Army", "rum": "Fleet", "ukr": "Army", "lvn": "Army"})
			// Ownership only: control holds non-SC land provinces, SC colours follow supplyCenters.
			scs := s["supplyCenters"].(map[string]any)
			scs["swe"], scs["rum"] = "Russia", "Russia"
		},
		moves: []scenarioMove{
			{key: "mos-army", orders: [][]string{{"mos", "Build", "Army"}}},
			{key: "stp-fleet-sc", orders: [][]string{{"stp/sc", "Build", "Fleet"}}},
			{key: "none", orders: [][]string{}},
		},
	},
	{
		file:  "f-disband.json",
		cfg:   gameCfg(1, "Austria"),
		about: "F-DISBAND: Fall 1901 Adjustment, Austria owns vie bud (Italy took tri), units A vie, A bud, A gal, F alb (mustDisband 2)",
		edit: func(t *testing.T, s map[string]any) {
			s["phase"] = phaseObj(1901, "Fall", "Adjustment")
			removeUnits(s, "tri", "ven")
			setUnits(s, "Austria", map[string]string{"gal": "Army", "alb": "Fleet"})
			setUnits(s, "Italy", map[string]string{"tri": "Army"})
			s["supplyCenters"].(map[string]any)["tri"] = "Italy"
		},
		// VAL-ANIM-001/013 (the orders are not pending: the order-entry tests start without them).
		// The same Ready is the order-entry move gal-alb (VAL-ORD-017).
		submit:     map[string][][]string{"Austria": {{"gal", "Disband"}, {"alb", "Disband"}}},
		expect:     expectDisband,
		expectMove: "gal-alb",
		moves:      []scenarioMove{{key: "none", orders: [][]string{}}},
	},
	// Game-over saves of VAL-ORD-034.
	{
		file:  "f-solo.json",
		cfg:   gameCfg(1, "England"),
		about: "F-SOLO: Fall 1901 Movement, England owns 17 SCs (not rum) and has A ukr (and F lon); the only other unit is the French A por, far from rum",
		edit: func(t *testing.T, s map[string]any) {
			s["phase"] = phaseObj(1901, "Fall", "Movement")
			s["units"] = map[string]any{"ukr": unit("England", "Army"), "lon": unit("England", "Fleet"), "por": unit("France", "Army")}
			var all []string
			for p := range classicalSCs {
				all = append(all, p)
			}
			sort.Strings(all)
			scs := map[string]any{}
			n := 0
			for _, p := range all {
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
		},
		moves: []scenarioMove{{key: "ukr-rum", orders: [][]string{{"ukr", "Move", "rum"}}}},
	},
	{
		file:  "f-cap.json",
		cfg:   gameCfg(1, "England"),
		about: "F-CAP: the start position with phase Fall 1931 Movement (the last year of classical), human England",
		edit: func(t *testing.T, s map[string]any) {
			s["phase"] = phaseObj(1931, "Fall", "Movement")
		},
		moves: []scenarioMove{{key: "none", orders: [][]string{}}},
	},
	{
		file:  "f-elim.json",
		cfg:   gameCfg(1, "Austria"),
		about: "F-ELIM: Fall 1901 Adjustment, human Austria owns no SC (Italy holds vie bud tri) and has one army in gal",
		edit: func(t *testing.T, s map[string]any) {
			s["phase"] = phaseObj(1901, "Fall", "Adjustment")
			removeUnits(s, "vie", "bud", "tri")
			setUnits(s, "Austria", map[string]string{"gal": "Army"})
			scs := s["supplyCenters"].(map[string]any)
			scs["vie"], scs["bud"], scs["tri"] = "Italy", "Italy", "Italy"
		},
		moves: []scenarioMove{{key: "none", orders: [][]string{}}},
	},
}

// scenarioAdvanceState replays one scripted move of a committed scenario and returns the new State.
func scenarioAdvanceState(t *testing.T, name, key string) map[string]any {
	t.Helper()
	for _, s := range scenarioSpecs {
		if s.file != name+".json" {
			continue
		}
		human := humanOf(t, s.cfg)
		for _, m := range scenarioMoves(t, s, human) {
			if m.key == key {
				raw, err := os.ReadFile(filepath.Join("testdata", "scenarios", s.file))
				if err != nil {
					t.Fatal(err)
				}
				return scenarioMoveExport(t, string(raw), human, m)["advance"].(map[string]any)["state"].(map[string]any)
			}
		}
	}
	t.Fatalf("no move %s of %s", key, name)
	return nil
}

// loadScenario loads the committed save of a scenario, as the validator does with corecli state.
func loadScenario(t *testing.T, name string) (string, map[string]any) {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("testdata", "scenarios", name+".json"))
	if err != nil {
		t.Fatal(err)
	}
	res := callObj(t, "Load", string(raw))
	return res["gameId"].(string), res["state"].(map[string]any)
}

// classicalDistances returns the base-province graph distance from src to every province.
func classicalDistances(t *testing.T, src string) map[string]int {
	t.Helper()
	g := callObj(t, "GraphJSON", "classical")
	base := map[string]string{}
	for _, n := range list(g["nodes"]) {
		m := n.(map[string]any)
		base[m["id"].(string)] = m["province"].(string)
	}
	adj := map[string]map[string]bool{}
	for _, e := range list(g["edges"]) {
		m := e.(map[string]any)
		a, b := base[m["from"].(string)], base[m["to"].(string)]
		if adj[a] == nil {
			adj[a] = map[string]bool{}
		}
		adj[a][b] = true
	}
	dist := map[string]int{src: 0}
	queue := []string{src}
	for len(queue) > 0 {
		p := queue[0]
		queue = queue[1:]
		for q := range adj[p] {
			if _, ok := dist[q]; !ok {
				dist[q] = dist[p] + 1
				queue = append(queue, q)
			}
		}
	}
	return dist
}

func treeKeysAt(t *testing.T, tree map[string]any, path ...string) []string {
	t.Helper()
	n := tree
	for _, k := range path {
		next, ok := n[k].(map[string]any)
		if !ok {
			t.Fatalf("tree has no %v", path)
		}
		n = next
	}
	return keys(n)
}

func wantPhase(t *testing.T, st map[string]any, want string) {
	t.Helper()
	if got := phaseStr(st["phase"]); got != want {
		t.Fatalf("phase %s, want %s", got, want)
	}
}

func wantNationUnits(t *testing.T, st map[string]any, nation string, want ...string) {
	t.Helper()
	sort.Strings(want)
	if got := nationUnits(st, nation); !reflect.DeepEqual(got, want) {
		t.Fatalf("%s units %v, want %v", nation, got, want)
	}
}

func unitAt(st map[string]any, province string) bool {
	for u := range unitSet(st["units"]) {
		if strings.SplitN(u.Province, "/", 2)[0] == province {
			return true
		}
	}
	return false
}

func TestScenarioDescriptions(t *testing.T) {
	t.Run("f-convoy", func(t *testing.T) {
		id, st := loadScenario(t, "f-convoy")
		wantPhase(t, st, "Spring 1901 Movement")
		if st["human"] != "England" {
			t.Fatalf("human %v", st["human"])
		}
		wantNationUnits(t, st, "England", "F nth", "A yor", "F lon")
		for _, centre := range []string{"nth", "yor", "nwy"} {
			dist := classicalDistances(t, centre)
			for u := range unitSet(st["units"]) {
				p := strings.SplitN(u.Province, "/", 2)[0]
				if d, ok := dist[p]; ok && d <= 2 && u.Nation != "England" {
					t.Fatalf("%s %s is %d provinces from %s", u.Nation, u.Province, d, centre)
				}
			}
		}
		tree := legalTree(t, id, "England")
		if got := treeKeysAt(t, tree, "nth", "Convoy", "yor"); !hasString(got, "nwy") {
			t.Fatalf("nth Convoy yor destinations %v", got)
		}
		if got := treeKeysAt(t, tree, "yor", "MoveViaConvoy"); !hasString(got, "nwy") {
			t.Fatalf("yor MoveViaConvoy %v", got)
		}
		// VAL-ORD-008 core part: the convoyed move succeeds through nth.
		res := submit(t, id, "England", [][]string{{"nth", "Convoy", "yor", "nwy"}, {"yor", "MoveViaConvoy", "nwy"}})
		if res["accepted"].(float64) != 2 {
			t.Fatalf("submit %v", res)
		}
		adv := callObj(t, "Advance", id)
		found := false
		for _, m := range list(list(adv["phases"])[0].(map[string]any)["moves"]) {
			mv := m.(map[string]any)
			if mv["from"] == "yor" && mv["to"] == "nwy" && hasString(strs(mv["via"]), "nth") {
				found = true
			}
		}
		if !found {
			t.Fatalf("no move yor→nwy via nth in %v", list(adv["phases"])[0])
		}
	})
	t.Run("f-coast", func(t *testing.T) {
		id, st := loadScenario(t, "f-coast")
		wantPhase(t, st, "Spring 1901 Movement")
		if st["human"] != "France" {
			t.Fatalf("human %v", st["human"])
		}
		wantNationUnits(t, st, "France", "F mid", "A par")
		if unitAt(st, "spa") {
			t.Fatal("spa is occupied")
		}
		tree := legalTree(t, id, "France")
		moves := treeKeysAt(t, tree, "mid", "Move")
		if !hasString(moves, "spa/nc") || !hasString(moves, "spa/sc") || hasString(moves, "spa") {
			t.Fatalf("mid Move %v", moves)
		}
	})
	t.Run("f-retreat", func(t *testing.T) {
		id, st := loadScenario(t, "f-retreat")
		wantPhase(t, st, "Fall 1901 Retreat")
		wantNationUnits(t, st, "England", "F nth", "F lon")
		d := list(st["dislodged"])
		if len(d) != 1 {
			t.Fatalf("dislodged %v", d)
		}
		dm := d[0].(map[string]any)
		if dm["province"] != "hol" || dm["nation"] != "England" || dm["type"] != "Army" || dm["attackerFrom"] != "ruh" {
			t.Fatalf("dislodged %v", dm)
		}
		units := unitMap(t, st["units"])
		if units["hol"] != "Germany Army" || units["hel"] != "Germany Fleet" {
			t.Fatalf("German units %v", units)
		}
		if unitAt(st, "bel") || unitAt(st, "kie") {
			t.Fatal("bel or kie occupied")
		}
		tree := legalTree(t, id, "England")
		if got := keys(tree); !reflect.DeepEqual(got, []string{"hol"}) {
			t.Fatalf("roots %v", got)
		}
		if got := treeKeysAt(t, tree, "hol", "Move"); !reflect.DeepEqual(got, []string{"bel", "kie"}) {
			t.Fatalf("hol retreats %v", got)
		}
	})
	t.Run("f-build", func(t *testing.T) {
		id, st := loadScenario(t, "f-build")
		wantPhase(t, st, "Fall 1901 Adjustment")
		wantNationUnits(t, st, "Russia", "A swe", "F rum", "A ukr", "A lvn")
		var owned []string
		for p, n := range st["supplyCenters"].(map[string]any) {
			if n == "Russia" {
				owned = append(owned, p)
			}
		}
		sort.Strings(owned)
		if !reflect.DeepEqual(owned, []string{"mos", "rum", "sev", "stp", "swe", "war"}) {
			t.Fatalf("Russian SCs %v", owned)
		}
		for _, p := range []string{"stp", "mos", "war", "sev"} {
			if unitAt(st, p) {
				t.Fatalf("%s occupied", p)
			}
		}
		lo := callObj(t, "LegalOrders", id, "Russia")
		if lo["maxOrders"].(float64) != 2 {
			t.Fatalf("maxOrders %v", lo["maxOrders"])
		}
	})
	t.Run("f-disband", func(t *testing.T) {
		id, st := loadScenario(t, "f-disband")
		wantPhase(t, st, "Fall 1901 Adjustment")
		wantNationUnits(t, st, "Austria", "A vie", "A bud", "A gal", "F alb")
		lo := callObj(t, "LegalOrders", id, "Austria")
		if lo["mustDisband"].(float64) != 2 {
			t.Fatalf("mustDisband %v", lo["mustDisband"])
		}
	})
	t.Run("f-solo", func(t *testing.T) {
		id, st := loadScenario(t, "f-solo")
		wantPhase(t, st, "Fall 1901 Movement")
		if st["human"] != "England" || st["finished"].(bool) {
			t.Fatalf("human %v finished %v", st["human"], st["finished"])
		}
		if n := st["scCounts"].(map[string]any)["England"]; n != 17.0 {
			t.Fatalf("England SCs %v", n)
		}
		if owner := st["supplyCenters"].(map[string]any)["rum"]; owner != nil {
			t.Fatalf("rum owned by %v", owner)
		}
		wantNationUnits(t, st, "England", "A ukr", "F lon")
		dist := classicalDistances(t, "rum")
		for u := range unitSet(st["units"]) {
			if d := dist[base(u.Province)]; d <= 2 && u.Nation != "England" {
				t.Fatalf("%s %s is %d provinces from rum", u.Nation, u.Province, d)
			}
		}
		if got := treeKeysAt(t, legalTree(t, id, "England"), "ukr", "Move"); !hasString(got, "rum") {
			t.Fatalf("ukr Move %v", got)
		}
	})
	t.Run("f-cap", func(t *testing.T) {
		_, st := loadScenario(t, "f-cap")
		wantPhase(t, st, "Fall 1931 Movement")
		wantNationUnits(t, st, "England", "F edi", "F lon", "A lvp")
		if len(list(st["units"])) != 22 || st["finished"].(bool) {
			t.Fatalf("units %d finished %v", len(list(st["units"])), st["finished"])
		}
	})
	t.Run("f-elim", func(t *testing.T) {
		id, st := loadScenario(t, "f-elim")
		wantPhase(t, st, "Fall 1901 Adjustment")
		if st["human"] != "Austria" {
			t.Fatalf("human %v", st["human"])
		}
		wantNationUnits(t, st, "Austria", "A gal")
		if n, ok := st["scCounts"].(map[string]any)["Austria"]; ok && n != 0.0 {
			t.Fatalf("Austria SCs %v", n)
		}
		if lo := callObj(t, "LegalOrders", id, "Austria"); lo["mustDisband"].(float64) != 1 {
			t.Fatalf("mustDisband %v", lo["mustDisband"])
		}
	})
}

// The scripted moves exported for the Kotlin fake engine give the results the order-entry
// assertions expect from the real core (VAL-ORD-011, 012, 014, 016, 017, 018, 034).
func TestScenarioAdvances(t *testing.T) {
	t.Run("f-retreat retreat-bel", func(t *testing.T) {
		st := scenarioAdvanceState(t, "f-retreat", "retreat-bel")
		if units := unitMap(t, st["units"]); units["bel"] != "England Army" {
			t.Fatalf("bel %q", units["bel"])
		}
		if len(list(st["dislodged"])) != 0 {
			t.Fatalf("dislodged %v", st["dislodged"])
		}
	})
	t.Run("f-retreat disband", func(t *testing.T) {
		st := scenarioAdvanceState(t, "f-retreat", "disband")
		units := unitMap(t, st["units"])
		for _, p := range []string{"hol", "bel", "kie"} {
			if strings.HasPrefix(units[p], "England") {
				t.Fatalf("English unit at %s", p)
			}
		}
		if len(list(st["dislodged"])) != 0 {
			t.Fatalf("dislodged %v", st["dislodged"])
		}
	})
	t.Run("f-build mos-army", func(t *testing.T) {
		st := scenarioAdvanceState(t, "f-build", "mos-army")
		wantPhase(t, st, "Spring 1902 Movement")
		wantNationUnits(t, st, "Russia", "A swe", "F rum", "A ukr", "A lvn", "A mos")
	})
	t.Run("f-build stp-fleet-sc", func(t *testing.T) {
		st := scenarioAdvanceState(t, "f-build", "stp-fleet-sc")
		wantNationUnits(t, st, "Russia", "A swe", "F rum", "A ukr", "A lvn", "F stp/sc")
	})
	t.Run("f-build none", func(t *testing.T) {
		st := scenarioAdvanceState(t, "f-build", "none")
		wantPhase(t, st, "Spring 1902 Movement")
		wantNationUnits(t, st, "Russia", "A swe", "F rum", "A ukr", "A lvn")
	})
	t.Run("f-disband gal-alb", func(t *testing.T) {
		st := scenarioAdvanceState(t, "f-disband", "gal-alb")
		wantNationUnits(t, st, "Austria", "A vie", "A bud")
	})
	t.Run("f-disband none", func(t *testing.T) {
		st := scenarioAdvanceState(t, "f-disband", "none")
		if got := nationUnits(st, "Austria"); len(got) != 2 {
			t.Fatalf("Austria units %v", got)
		}
	})
	for _, c := range []struct {
		name, key, winner string
		draw              bool
	}{
		{"f-solo", "ukr-rum", "England", false},
		{"f-cap", "none", "", true},
		{"f-elim", "none", "", false},
	} {
		t.Run(c.name+" game over", func(t *testing.T) {
			st := scenarioAdvanceState(t, c.name, c.key)
			if !st["finished"].(bool) || st["winner"] != c.winner || st["draw"].(bool) != c.draw {
				t.Fatalf("finished %v winner %v draw %v", st["finished"], st["winner"], st["draw"])
			}
		})
	}
}

func hasString(list []string, s string) bool {
	for _, x := range list {
		if x == s {
			return true
		}
	}
	return false
}
