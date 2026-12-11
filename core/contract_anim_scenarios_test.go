package core_test

import (
	"encoding/json"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
)

// Turn-animation scenario saves (validation contract, "Turn animation" area notes, VAL-ANIM-001):
// classical, human England, botLevel random, crafted from a seed-1 NewGame. They are part of
// scenarioSpecs (contract_scenarios_test.go), which writes and checks them, their Android copies
// and their expected Advance outputs. The human's orders are pending in the save, so Load +
// Advance (or `corecli advance <copy>`) gives the outcome. Bot units are at least 2 provinces
// away from every named province; where a bot's order could change the outcome, that bot's
// orders are pending in the save too (it still is a bot: its later phases are played by the bot).

func pending(orders map[string][][]string) func(save map[string]any) {
	return func(save map[string]any) {
		p := map[string]any{}
		for n, o := range orders {
			p[n] = o
		}
		save["pendingOrders"] = p
	}
}

// reportPhases returns the Advance output's phase reports.
func reportPhases(t *testing.T, adv map[string]any) []map[string]any {
	t.Helper()
	var res []map[string]any
	for _, r := range list(adv["phases"]) {
		res = append(res, r.(map[string]any))
	}
	if len(res) == 0 {
		t.Fatal("no phase reports")
	}
	return res
}

func wantPhases(t *testing.T, reps []map[string]any, want ...string) {
	t.Helper()
	var got []string
	for _, r := range reps {
		got = append(got, phaseStr(r["phase"]))
	}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("report phases %v, want %v", got, want)
	}
}

// orderResult returns the result and detail of the report's order from src (of nation).
func orderResult(t *testing.T, rep map[string]any, nation, src string) (string, string) {
	t.Helper()
	for _, x := range list(rep["orders"]) {
		o := x.(map[string]any)
		if o["nation"] == nation && tokens(o["order"])[0] == src {
			d, _ := o["detail"].(string)
			return o["result"].(string), d
		}
	}
	t.Fatalf("%s: no %s order from %s in %v", phaseStr(rep["phase"]), nation, src, rep["orders"])
	return "", ""
}

func wantResult(t *testing.T, rep map[string]any, nation, src, result string) {
	t.Helper()
	if got, d := orderResult(t, rep, nation, src); got != result {
		t.Fatalf("%s %s order: %s (%s), want %s", nation, src, got, d, result)
	}
}

// hasEntry reports whether the report list key holds an entry with all of the fields of want.
func hasEntry(rep map[string]any, key string, want map[string]any) bool {
	for _, x := range list(rep[key]) {
		e := x.(map[string]any)
		ok := true
		for k, v := range want {
			if toJSONString(e[k]) != toJSONString(v) {
				ok = false
			}
		}
		if ok {
			return true
		}
	}
	return false
}

func wantEntry(t *testing.T, rep map[string]any, key string, want map[string]any) {
	t.Helper()
	if !hasEntry(rep, key, want) {
		t.Fatalf("%s: no %s entry %v in %v", phaseStr(rep["phase"]), key, want, rep[key])
	}
}

func wantLen(t *testing.T, rep map[string]any, key string, n int) {
	t.Helper()
	if got := len(list(rep[key])); got != n {
		t.Fatalf("%s: %d %s entries, want %d: %v", phaseStr(rep["phase"]), got, key, n, rep[key])
	}
}

func toJSONString(v any) string {
	raw, err := json.Marshal(v)
	if err != nil {
		panic(err)
	}
	return string(raw)
}

func advState(adv map[string]any) map[string]any { return adv["state"].(map[string]any) }

var animationScenarioSpecs = []scenarioSpec{
	{
		file:  "f-move.json",
		cfg:   gameCfg(1, "England"),
		about: "F-MOVE: Spring 1901 Movement, England A lvp, F edi, F lon (start); pending lvp Move wal, edi Hold, lon Hold",
		edit: func(t *testing.T, s map[string]any) {
			pending(map[string][][]string{"England": {{"lvp", "Move", "wal"}, {"edi", "Hold"}, {"lon", "Hold"}}})(s)
		},
		expect: func(t *testing.T, adv map[string]any) {
			m := reportPhases(t, adv)[0]
			wantPhases(t, []map[string]any{m}, "Spring 1901 Movement")
			wantEntry(t, m, "moves", map[string]any{"from": "lvp", "to": "wal", "nation": "England", "type": "Army"})
			wantResult(t, m, "England", "lvp", "success")
			wantResult(t, m, "England", "edi", "success")
			wantResult(t, m, "England", "lon", "success")
			for _, mv := range list(m["moves"]) {
				if f := mv.(map[string]any)["from"]; f == "edi" || f == "lon" {
					t.Fatalf("%s moved", f)
				}
			}
		},
	},
	{
		file:  "f-bounce.json",
		cfg:   gameCfg(1, "England"),
		about: "F-BOUNCE: Spring 1901 Movement, England A lvp, F edi, A yor, F lon; pending lvp Move yor (bounces off the holding yor army), yor Hold, edi Hold, lon Hold",
		edit: func(t *testing.T, s map[string]any) {
			setUnits(s, "England", map[string]string{"yor": "Army"})
			pending(map[string][][]string{"England": {{"lvp", "Move", "yor"}, {"yor", "Hold"}, {"edi", "Hold"}, {"lon", "Hold"}}})(s)
		},
		expect: func(t *testing.T, adv map[string]any) {
			m := reportPhases(t, adv)[0]
			wantResult(t, m, "England", "lvp", "bounce")
			wantResult(t, m, "England", "yor", "success")
			// A bounce off a holding unit is not in godip's bounces; core derives the entry.
			wantEntry(t, m, "bounces", map[string]any{"province": "yor", "nations": []string{"England"}})
			units := unitMap(t, advState(adv)["units"])
			if units["lvp"] != "England Army" || units["yor"] != "England Army" {
				t.Fatalf("units after the bounce %v", units)
			}
		},
	},
	{
		file:  "f-bounce-standoff.json",
		cfg:   gameCfg(1, "England"),
		about: "F-BOUNCE stand-off variant: Spring 1901 Movement, England A lvp, F edi, F lon (start); pending lvp Move wal, lon Move wal, edi Hold",
		edit: func(t *testing.T, s map[string]any) {
			pending(map[string][][]string{"England": {{"lvp", "Move", "wal"}, {"lon", "Move", "wal"}, {"edi", "Hold"}}})(s)
		},
		expect: func(t *testing.T, adv map[string]any) {
			m := reportPhases(t, adv)[0]
			wantResult(t, m, "England", "lvp", "bounce")
			wantResult(t, m, "England", "lon", "bounce")
			wantEntry(t, m, "bounces", map[string]any{"province": "wal", "nations": []string{"England"}})
			if unitAt(advState(adv), "wal") {
				t.Fatal("wal occupied after the stand-off")
			}
		},
	},
	{
		file: "f-support-cut.json",
		cfg:  gameCfg(1, "England"),
		about: "F-SUPPORT-CUT: Spring 1901 Movement, England F eng, F nth; Germany (bot) F hel, A bel (kie removed), France bre removed; " +
			"pending England eng Move bel, nth Support eng bel; pending Germany hel Move nth (cuts the support), bel Hold",
		edit: func(t *testing.T, s map[string]any) {
			removeUnits(s, "lon", "edi", "lvp", "kie", "bre")
			setUnits(s, "England", map[string]string{"eng": "Fleet", "nth": "Fleet"})
			setUnits(s, "Germany", map[string]string{"hel": "Fleet", "bel": "Army"})
			pending(map[string][][]string{
				"England": {{"eng", "Move", "bel"}, {"nth", "Support", "eng", "bel"}},
				"Germany": {{"hel", "Move", "nth"}, {"bel", "Hold"}},
			})(s)
		},
		expect: func(t *testing.T, adv map[string]any) {
			m := reportPhases(t, adv)[0]
			wantResult(t, m, "England", "nth", "supportCut")
			if _, d := orderResult(t, m, "England", "nth"); d != "ErrSupportBroken:hel" {
				t.Fatalf("nth detail %q", d)
			}
			wantResult(t, m, "England", "eng", "bounce")
			wantResult(t, m, "Germany", "hel", "bounce")
			wantResult(t, m, "Germany", "bel", "success")
			wantEntry(t, m, "bounces", map[string]any{"province": "bel", "nations": []string{"England"}})
			wantEntry(t, m, "bounces", map[string]any{"province": "nth", "nations": []string{"Germany"}})
			wantLen(t, m, "dislodged", 0)
		},
	},
	{
		file: "f-dislodge.json",
		cfg:  gameCfg(1, "England"),
		about: "F-DISLODGE: Spring 1901 Movement, England A swe, F ska, A kie; Germany (bot) A den is the only German unit; " +
			"pending swe Move den, ska Support swe den, kie Hold; den has no retreat (kie held, swe is the attacker's origin)",
		edit: func(t *testing.T, s map[string]any) {
			removeUnits(s, "lon", "edi", "lvp", "kie", "ber", "mun")
			setUnits(s, "England", map[string]string{"swe": "Army", "ska": "Fleet", "kie": "Army"})
			setUnits(s, "Germany", map[string]string{"den": "Army"})
			pending(map[string][][]string{"England": {{"swe", "Move", "den"}, {"ska", "Support", "swe", "den"}, {"kie", "Hold"}}})(s)
		},
		expect: func(t *testing.T, adv map[string]any) {
			reps := reportPhases(t, adv)
			m := reps[0]
			wantPhases(t, []map[string]any{m}, "Spring 1901 Movement")
			wantEntry(t, m, "moves", map[string]any{"from": "swe", "to": "den", "nation": "England", "type": "Army"})
			wantEntry(t, m, "dislodged", map[string]any{"province": "den", "nation": "Germany", "type": "Army", "by": "swe"})
			wantEntry(t, m, "disbanded", map[string]any{"province": "den", "nation": "Germany", "type": "Army"})
			wantResult(t, m, "Germany", "den", "dislodged")
			st := advState(adv)
			wantPhase(t, st, "Fall 1901 Movement")
			if len(list(st["dislodged"])) != 0 || unitMap(t, st["units"])["den"] != "England Army" {
				t.Fatalf("state after: units %v dislodged %v", st["units"], st["dislodged"])
			}
		},
	},
	{
		file: "f-convoy-sc.json",
		cfg:  gameCfg(1, "England"),
		about: "F-CONVOY-SC: Fall 1901 Movement, England A wal, F eng, F nth, SCs lon edi lvp; nwy empty neutral SC (France bre and Russia stp removed); " +
			"pending eng Convoy wal nwy, nth Convoy wal nwy, wal MoveViaConvoy nwy",
		edit: editConvoySC,
		expect: func(t *testing.T, adv map[string]any) {
			reps := reportPhases(t, adv)
			wantPhases(t, reps, "Fall 1901 Movement", "Fall 1901 Retreat")
			wantEntry(t, reps[0], "moves", map[string]any{"from": "wal", "to": "nwy", "nation": "England", "type": "Army", "via": []string{"eng", "nth"}})
			wantEntry(t, reps[1], "scChanges", map[string]any{"province": "nwy", "from": "", "to": "England"})
			st := advState(adv)
			wantPhase(t, st, "Fall 1901 Adjustment")
			if st["adjustments"].(map[string]any)["England"].(float64) != 1 {
				t.Fatalf("England adjustment %v", st["adjustments"])
			}
		},
	},
	{
		file: "f-multi.json",
		cfg:  gameCfg(1, "England"),
		about: "F-MULTI: Fall 1901 Movement, England A swe, F ska, A kie, F lon, F edi, SCs lon edi lvp; Germany (bot) A den, A mun, SCs ber mun kie; " +
			"pending England swe Move den, ska Support swe den, kie Hold, lon Hold, edi Hold; pending Germany den Hold, mun Hold " +
			"(mun Support den kie with den Move kie would dislodge kie)",
		edit: func(t *testing.T, s map[string]any) {
			s["phase"] = phaseObj(1901, "Fall", "Movement")
			removeUnits(s, "lvp", "kie", "ber")
			setUnits(s, "England", map[string]string{"swe": "Army", "ska": "Fleet", "kie": "Army"})
			setUnits(s, "Germany", map[string]string{"den": "Army"})
			pending(map[string][][]string{
				"England": {{"swe", "Move", "den"}, {"ska", "Support", "swe", "den"}, {"kie", "Hold"}, {"lon", "Hold"}, {"edi", "Hold"}},
				"Germany": {{"den", "Hold"}, {"mun", "Hold"}},
			})(s)
		},
		expect: func(t *testing.T, adv map[string]any) {
			reps := reportPhases(t, adv)
			wantPhases(t, reps, "Fall 1901 Movement", "Fall 1901 Retreat", "Fall 1901 Adjustment")
			wantEntry(t, reps[0], "moves", map[string]any{"from": "swe", "to": "den"})
			wantEntry(t, reps[0], "dislodged", map[string]any{"province": "den", "nation": "Germany", "by": "swe"})
			wantEntry(t, reps[0], "disbanded", map[string]any{"province": "den", "nation": "Germany"})
			wantEntry(t, reps[1], "scChanges", map[string]any{"province": "den", "from": "", "to": "England"})
			wantEntry(t, reps[1], "scChanges", map[string]any{"province": "kie", "from": "Germany", "to": "England"})
			wantEntry(t, reps[2], "built", map[string]any{"nation": "Germany"})
			st := advState(adv)
			wantPhase(t, st, "Spring 1902 Movement")
			counts := st["scCounts"].(map[string]any)
			if counts["England"].(float64) != 5 || counts["Germany"].(float64) != 2 {
				t.Fatalf("SC counts %v", counts)
			}
			wantNationUnits(t, st, "England", "A den", "A kie", "F edi", "F lon", "F ska")
		},
	},
	{
		file:  "f-build-a.json",
		cfg:   gameCfg(1, "England"),
		about: "F-BUILD-A: the Fall 1901 Adjustment reached from F-CONVOY-SC (England +1); pending edi Build Army",
		edit:  editConvoySC,
		play: func(t *testing.T, id string) {
			callObj(t, "Advance", id)
			if r := submit(t, id, "England", [][]string{{"edi", "Build", "Army"}}); r["accepted"].(float64) != 1 {
				t.Fatalf("build refused: %v", r)
			}
		},
		expect: func(t *testing.T, adv map[string]any) {
			reps := reportPhases(t, adv)
			wantPhases(t, reps, "Fall 1901 Adjustment")
			wantEntry(t, reps[0], "built", map[string]any{"province": "edi", "nation": "England", "type": "Army"})
			wantPhase(t, advState(adv), "Spring 1902 Movement")
		},
	},
	{
		// For the OPPO animation benchmark (VAL-ANIM-020): every nation's Fall orders are
		// pending, so the outcome is fixed; the bots play the Retreat and Adjustment.
		file: "f-perf.json",
		cfg:  gameCfg(1, "England"),
		about: "F-PERF: Fall 1901 Movement, start units except Turkey A arm, F bla, A con; every nation's orders pending: " +
			"18 moves, a gal stand-off (Austria, Russia), Turkey dislodges F sev (the Russian bot retreats or disbands it), SCs ser spa den bul sev change",
		edit: func(t *testing.T, s map[string]any) {
			s["phase"] = phaseObj(1901, "Fall", "Movement")
			removeUnits(s, "smy", "ank")
			setUnits(s, "Turkey", map[string]string{"arm": "Army", "bla": "Fleet"})
			pending(map[string][][]string{
				"Austria": {{"vie", "Move", "gal"}, {"bud", "Move", "ser"}, {"tri", "Move", "alb"}},
				"England": {{"lon", "Move", "nth"}, {"edi", "Move", "nrg"}, {"lvp", "Move", "yor"}},
				"France":  {{"par", "Move", "bur"}, {"mar", "Move", "spa"}, {"bre", "Move", "mid"}},
				"Germany": {{"kie", "Move", "den"}, {"ber", "Move", "kie"}, {"mun", "Move", "ruh"}},
				"Italy":   {{"ven", "Move", "pie"}, {"rom", "Move", "apu"}, {"nap", "Move", "ion"}},
				"Russia":  {{"war", "Move", "gal"}, {"mos", "Move", "lvn"}, {"stp/sc", "Move", "bot"}, {"sev", "Hold"}},
				"Turkey":  {{"arm", "Move", "sev"}, {"bla", "Support", "arm", "sev"}, {"con", "Move", "bul"}},
			})(s)
		},
		expect: func(t *testing.T, adv map[string]any) {
			reps := reportPhases(t, adv)
			wantPhases(t, reps, "Fall 1901 Movement", "Fall 1901 Retreat", "Fall 1901 Adjustment")
			moves, bounces, dislodged, scChanges := 0, 0, 0, 0
			for _, r := range reps {
				moves += len(list(r["moves"]))
				bounces += len(list(r["bounces"]))
				dislodged += len(list(r["dislodged"]))
				scChanges += len(list(r["scChanges"]))
			}
			if moves < 15 || bounces < 1 || dislodged < 1 || scChanges < 1 {
				t.Fatalf("moves %d, bounces %d, dislodged %d, scChanges %d", moves, bounces, dislodged, scChanges)
			}
			wantLen(t, reps[0], "moves", 18)
			wantEntry(t, reps[0], "bounces", map[string]any{"province": "gal", "nations": []string{"Austria", "Russia"}})
			wantEntry(t, reps[0], "dislodged", map[string]any{"province": "sev", "nation": "Russia", "type": "Fleet", "by": "arm"})
			// Where F sev goes is the Russian bot's Retreat order (seed 1: rum), so only check
			// that the Retreat phase resolves it.
			if !hasEntry(reps[1], "retreats", map[string]any{"from": "sev"}) &&
				!hasEntry(reps[1], "disbanded", map[string]any{"province": "sev", "nation": "Russia"}) {
				t.Fatalf("F sev neither retreats nor disbands: retreats %v, disbanded %v", reps[1]["retreats"], reps[1]["disbanded"])
			}
			for _, p := range []string{"ser", "spa", "den", "bul", "sev"} {
				if !hasEntry(reps[1], "scChanges", map[string]any{"province": p}) {
					t.Fatalf("no SC change %s in %v", p, reps[1]["scChanges"])
				}
			}
			wantPhase(t, advState(adv), "Spring 1902 Movement")
		},
	},
	{
		// VAL-RES-011: a Movement whose Advance dislodges the player's own unit, so the game
		// stops at the player's Retreat. Every unit near the named provinces has a pending order.
		file: "f-own-dislodge.json",
		cfg:  gameCfg(1, "England"),
		about: "F-OWN-DISLODGE: Fall 1901 Movement, England A hol, F nth, F lon; Germany (bot) A ruh, F hel, A ber, A mun (kie removed); " +
			"pending England hol Hold, nth Hold, lon Hold; pending Germany ruh Move hol, hel Support ruh hol, ber Hold, mun Hold: " +
			"the English army in hol is dislodged and may retreat to bel or kie",
		edit: editOwnDislodge,
		expect: func(t *testing.T, adv map[string]any) {
			reps := reportPhases(t, adv)
			wantPhases(t, reps, "Fall 1901 Movement")
			m := reps[0]
			wantResult(t, m, "England", "hol", "dislodged")
			wantResult(t, m, "Germany", "ruh", "success")
			wantEntry(t, m, "dislodged", map[string]any{"province": "hol", "nation": "England", "type": "Army", "by": "ruh"})
			wantLen(t, m, "disbanded", 0)
			st := advState(adv)
			wantPhase(t, st, "Fall 1901 Retreat")
			d := list(st["dislodged"])
			if len(d) != 1 || d[0].(map[string]any)["province"] != "hol" || d[0].(map[string]any)["nation"] != "England" {
				t.Fatalf("dislodged after the Movement %v", d)
			}
			if units := unitMap(t, st["units"]); units["hol"] != "Germany Army" || unitAt(st, "bel") || unitAt(st, "kie") {
				t.Fatalf("units after the Movement %v", st["units"])
			}
		},
	},
	{
		// The Retreat F-OWN-DISLODGE stops at (its Save after the Advance): the player's Ready
		// retreat-bel continues that game in the Kotlin fake engine.
		file:  "f-own-retreat.json",
		cfg:   gameCfg(1, "England"),
		about: "F-OWN-RETREAT: F-OWN-DISLODGE after its Advance (Fall 1901 Retreat, English A hol dislodged from ruh); submit hol Move bel",
		edit:  editOwnDislodge,
		play: func(t *testing.T, id string) {
			callObj(t, "Advance", id)
		},
		submit:     map[string][][]string{"England": {{"hol", "Move", "bel"}}},
		expect:     expectRetreat,
		expectMove: "retreat-bel",
	},
}

func editOwnDislodge(t *testing.T, s map[string]any) {
	s["phase"] = phaseObj(1901, "Fall", "Movement")
	removeUnits(s, "edi", "lvp", "kie")
	setUnits(s, "England", map[string]string{"hol": "Army", "nth": "Fleet"})
	setUnits(s, "Germany", map[string]string{"ruh": "Army", "hel": "Fleet"})
	pending(map[string][][]string{
		"England": {{"hol", "Hold"}, {"nth", "Hold"}, {"lon", "Hold"}},
		"Germany": {{"ruh", "Move", "hol"}, {"hel", "Support", "ruh", "hol"}, {"ber", "Hold"}, {"mun", "Hold"}},
	})(s)
}

func editConvoySC(t *testing.T, s map[string]any) {
	s["phase"] = phaseObj(1901, "Fall", "Movement")
	removeUnits(s, "lon", "edi", "lvp", "bre", "stp/sc")
	setUnits(s, "England", map[string]string{"wal": "Army", "eng": "Fleet", "nth": "Fleet"})
	pending(map[string][][]string{"England": {{"eng", "Convoy", "wal", "nwy"}, {"nth", "Convoy", "wal", "nwy"}, {"wal", "MoveViaConvoy", "nwy"}}})(s)
}

func expectRetreat(t *testing.T, adv map[string]any) {
	reps := reportPhases(t, adv)
	wantPhases(t, []map[string]any{reps[0]}, "Fall 1901 Retreat")
	wantEntry(t, reps[0], "retreats", map[string]any{"from": "hol", "to": "bel"})
	if unitMap(t, advState(adv)["units"])["bel"] != "England Army" {
		t.Fatalf("no English army in bel: %v", advState(adv)["units"])
	}
}

func expectDisband(t *testing.T, adv map[string]any) {
	reps := reportPhases(t, adv)
	wantPhases(t, []map[string]any{reps[0]}, "Fall 1901 Adjustment")
	wantLen(t, reps[0], "disbanded", 2)
	wantEntry(t, reps[0], "disbanded", map[string]any{"province": "gal", "nation": "Austria", "type": "Army"})
	wantEntry(t, reps[0], "disbanded", map[string]any{"province": "alb", "nation": "Austria", "type": "Fleet"})
	wantNationUnits(t, advState(adv), "Austria", "A bud", "A vie")
}

// TestScenarioOutcomes (VAL-ANIM-001): the committed save of every scenario with an expected
// outcome, Loaded, with its submit orders, Advances to that outcome; the committed report file
// holds the same Advance output.
func TestScenarioOutcomes(t *testing.T) {
	n := 0
	for _, s := range scenarioSpecs {
		if s.expect == nil {
			continue
		}
		n++
		t.Run(strings.TrimSuffix(s.file, ".json"), func(t *testing.T) {
			raw, err := os.ReadFile(filepath.Join("testdata", "scenarios", s.file))
			if err != nil {
				t.Fatal(err)
			}
			out := scenarioAdvance(t, s, string(raw))
			s.expect(t, obj(t, out))
			rep, err := os.ReadFile(filepath.Join(scenarioReportDir, s.file))
			if err != nil {
				t.Fatal(err)
			}
			committed := obj(t, string(rep))
			if got := normaliseFixture(t, out); got != normaliseFixture(t, toJSON(t, committed["advance"])) {
				t.Fatalf("Advance differs from %s (run `go test . -run TestScenarioFixtures -update`)", s.file)
			}
		})
	}
	if n < 10 {
		t.Fatalf("%d scenarios with an expected outcome", n)
	}
}

// TestAnimationScenarioDescriptions checks each animation save against its description: phase,
// human, bot level, the units, and that every unit of another nation outside the named
// provinces is at least 2 provinces away from every named province.
func TestAnimationScenarioDescriptions(t *testing.T) {
	for _, c := range []struct {
		name, phase string
		england     []string
		named       []string
		others      map[string][]string
	}{
		{"f-move", "Spring 1901 Movement", []string{"A lvp", "F edi", "F lon"}, []string{"lvp", "wal", "edi", "lon"}, nil},
		{"f-bounce", "Spring 1901 Movement", []string{"A lvp", "F edi", "A yor", "F lon"}, []string{"lvp", "yor", "edi", "lon"}, nil},
		{"f-bounce-standoff", "Spring 1901 Movement", []string{"A lvp", "F edi", "F lon"}, []string{"lvp", "wal", "edi", "lon"}, nil},
		{"f-support-cut", "Spring 1901 Movement", []string{"F eng", "F nth"}, []string{"eng", "nth", "bel", "hel"},
			map[string][]string{"Germany": {"A ber", "A bel", "F hel", "A mun"}}},
		{"f-dislodge", "Spring 1901 Movement", []string{"A swe", "F ska", "A kie"}, []string{"swe", "ska", "kie", "den"},
			map[string][]string{"Germany": {"A den"}}},
		{"f-convoy-sc", "Fall 1901 Movement", []string{"A wal", "F eng", "F nth"}, []string{"wal", "eng", "nth", "nwy"}, nil},
		{"f-multi", "Fall 1901 Movement", []string{"A swe", "F ska", "A kie", "F lon", "F edi"},
			[]string{"swe", "ska", "kie", "den", "lon", "edi", "mun", "ber"}, map[string][]string{"Germany": {"A den", "A mun"}}},
		{"f-own-dislodge", "Fall 1901 Movement", []string{"A hol", "F nth", "F lon"},
			[]string{"hol", "ruh", "hel", "bel", "kie", "ber", "mun"},
			map[string][]string{"Germany": {"A ruh", "F hel", "A ber", "A mun"}}},
	} {
		t.Run(c.name, func(t *testing.T) {
			_, st := loadScenario(t, c.name)
			wantPhase(t, st, c.phase)
			if st["human"] != "England" {
				t.Fatalf("human %v", st["human"])
			}
			wantBotsRandom(t, c.name)
			wantNationUnits(t, st, "England", c.england...)
			for n, want := range c.others {
				wantNationUnits(t, st, n, want...)
			}
			named := map[string]bool{}
			for _, p := range c.named {
				named[p] = true
			}
			for _, p := range c.named {
				dist := classicalDistances(t, p)
				for u := range unitSet(st["units"]) {
					q := base(u.Province)
					if u.Nation != "England" && !named[q] && dist[q] < 2 {
						t.Fatalf("%s %s is %d province(s) from %s", u.Nation, u.Province, dist[q], p)
					}
				}
			}
		})
	}
	t.Run("f-build-a", func(t *testing.T) {
		_, st := loadScenario(t, "f-build-a")
		wantPhase(t, st, "Fall 1901 Adjustment")
		wantBotsRandom(t, "f-build-a")
		if st["adjustments"].(map[string]any)["England"].(float64) != 1 || unitAt(st, "edi") {
			t.Fatalf("England adjustment %v, edi occupied %v", st["adjustments"], unitAt(st, "edi"))
		}
		if got := toJSONString(st["pendingOrders"].(map[string]any)["England"]); got != `[["edi","Build","Army"]]` {
			t.Fatalf("pending %s", got)
		}
	})
}

func wantBotsRandom(t *testing.T, name string) {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("testdata", "scenarios", name+".json"))
	if err != nil {
		t.Fatal(err)
	}
	var s struct {
		BotLevels map[string]string `json:"botLevels"`
	}
	if err := json.Unmarshal(raw, &s); err != nil || len(s.BotLevels) != 6 {
		t.Fatalf("botLevels %v (%v)", s.BotLevels, err)
	}
	for n, l := range s.BotLevels {
		if l != "random" {
			t.Fatalf("%s plays %s", n, l)
		}
	}
}
