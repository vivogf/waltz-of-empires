package core_test

import (
	"encoding/json"
	"testing"
)

// Contract of the move-strength fields in each Advance phase report:
// strengths, holds and supports are written from godip's finished adjudication and must
// explain its outcome. Each case is a position the turn-results card shows.

type strengthCase struct {
	name   string
	human  string
	units  map[string]any
	orders map[string][][]string
	want   map[string]string // report key -> expected JSON
	// strength row by its from, for cases where the whole list adds nothing
	wantRow map[string]string
}

func canonJSON(t *testing.T, v any) string {
	t.Helper()
	b, err := json.Marshal(v)
	if err != nil {
		t.Fatal(err)
	}
	var x any
	if err := json.Unmarshal(b, &x); err != nil {
		t.Fatal(err)
	}
	b, _ = json.Marshal(x)
	return string(b)
}

func movementReport(t *testing.T, c strengthCase) map[string]any {
	t.Helper()
	id, _ := crafted(t, func(save map[string]any) {
		save["human"] = c.human
		save["units"] = c.units
	})
	for _, n := range sortedKeys(c.orders) {
		if res := submit(t, id, n, c.orders[n]); int(res["accepted"].(float64)) != len(c.orders[n]) {
			t.Fatalf("%s orders refused: %v", n, res)
		}
	}
	return callObj(t, "Advance", id)["phases"].([]any)[0].(map[string]any)
}

func checkStrengthCase(t *testing.T, c strengthCase) {
	t.Helper()
	rep := movementReport(t, c)
	for _, key := range []string{"strengths", "holds", "supports"} {
		want, ok := c.want[key]
		if !ok {
			continue
		}
		var w any
		if err := json.Unmarshal([]byte(want), &w); err != nil {
			t.Fatalf("bad expectation %s: %v", key, err)
		}
		if got, exp := canonJSON(t, rep[key]), canonJSON(t, w); got != exp {
			t.Errorf("%s %s:\n got  %s\n want %s", c.name, key, got, exp)
		}
	}
	for from, want := range c.wantRow {
		var w any
		if err := json.Unmarshal([]byte(want), &w); err != nil {
			t.Fatalf("bad expectation %s: %v", from, err)
		}
		got := "none"
		for _, row := range list(rep["strengths"]) {
			if row.(map[string]any)["from"] == from {
				got = canonJSON(t, row)
			}
		}
		if exp := canonJSON(t, w); got != exp {
			t.Errorf("%s strength row %s:\n got  %s\n want %s", c.name, from, got, exp)
		}
	}
}

func TestStrengthsBelgiumThreeToOneToOne(t *testing.T) {
	checkStrengthCase(t, strengthCase{
		name: "bel", human: "England",
		units: map[string]any{"bel": unit("England", "Fleet"), "pic": unit("France", "Army"),
			"bur": unit("France", "Army"), "eng": unit("France", "Fleet"), "ruh": unit("Germany", "Army")},
		orders: map[string][][]string{
			"England": {{"bel", "Hold"}},
			"France":  {{"pic", "Move", "bel"}, {"bur", "Support", "pic", "bel"}, {"eng", "Support", "pic", "bel"}},
			"Germany": {{"ruh", "Move", "bel"}},
		},
		want: map[string]string{
			"strengths": `[{"from":"pic","to":"bel","nation":"France","attack":3,"prevent":3,"supports":["bur","eng"]},
				{"from":"ruh","to":"bel","nation":"Germany","attack":1,"prevent":1,"supports":[]}]`,
			"holds": `[{"province":"bel","nation":"England","hold":1,"supports":[]}]`,
			"supports": `[{"at":"bur","nation":"France","unit":"pic","to":"bel","result":"counted"},
				{"at":"eng","nation":"France","unit":"pic","to":"bel","result":"counted"}]`,
		},
	})
}

func TestStrengthsVeniceTwoToTwo(t *testing.T) {
	checkStrengthCase(t, strengthCase{
		name: "ven", human: "Italy",
		units: map[string]any{"ven": unit("Italy", "Army"), "rom": unit("Italy", "Army"),
			"tri": unit("Austria", "Army"), "tyr": unit("Austria", "Army")},
		orders: map[string][][]string{
			"Italy":   {{"ven", "Hold"}, {"rom", "Support", "ven", "ven"}},
			"Austria": {{"tri", "Move", "ven"}, {"tyr", "Support", "tri", "ven"}},
		},
		want: map[string]string{
			"strengths": `[{"from":"tri","to":"ven","nation":"Austria","attack":2,"prevent":2,"supports":["tyr"]}]`,
			"holds":     `[{"province":"ven","nation":"Italy","hold":2,"supports":["rom"]}]`,
			"supports": `[{"at":"rom","nation":"Italy","unit":"ven","result":"counted"},
				{"at":"tyr","nation":"Austria","unit":"tri","to":"ven","result":"counted"}]`,
		},
	})
}

func TestStrengthsHeadOnHollandBelgium(t *testing.T) {
	checkStrengthCase(t, strengthCase{
		name: "hol-bel", human: "England",
		units: map[string]any{"hol": unit("Germany", "Army"), "ruh": unit("Germany", "Army"), "bel": unit("England", "Army")},
		orders: map[string][][]string{
			"Germany": {{"hol", "Move", "bel"}, {"ruh", "Support", "hol", "bel"}},
			"England": {{"bel", "Move", "hol"}},
		},
		want: map[string]string{
			"strengths": `[{"from":"bel","to":"hol","nation":"England","attack":1,"prevent":0,"headOn":true,"supports":[]},
				{"from":"hol","to":"bel","nation":"Germany","attack":2,"prevent":2,"headOn":true,"supports":["ruh"]}]`,
			"holds": `[{"province":"bel","nation":"England","hold":1,"supports":[]},
				{"province":"hol","nation":"Germany","hold":0,"supports":[]}]`,
			"supports": `[{"at":"ruh","nation":"Germany","unit":"hol","to":"bel","result":"counted"}]`,
		},
	})
}

func TestStrengthsOwnUnitBlocksNorway(t *testing.T) {
	checkStrengthCase(t, strengthCase{
		name: "nwy", human: "Russia",
		units:  map[string]any{"nwy": unit("Russia", "Fleet"), "fin": unit("Russia", "Army")},
		orders: map[string][][]string{"Russia": {{"nwy", "Hold"}, {"fin", "Move", "nwy"}}},
		want: map[string]string{
			"strengths": `[{"from":"fin","to":"nwy","nation":"Russia","attack":0,"prevent":1,"supports":[]}]`,
			"holds":     `[{"province":"nwy","nation":"Russia","hold":1,"supports":[]}]`,
			"supports":  `[]`,
		},
	})
}

// DATC 6.D.33-style: a support that would dislodge its own nation's unit is not counted in
// the attack, but still counts against other movers (prevent).
func TestStrengthsSupportThatWouldDislodgeOwnIsNotCounted(t *testing.T) {
	checkStrengthCase(t, strengthCase{
		name: "gal", human: "Russia",
		units: map[string]any{"gal": unit("Russia", "Army"), "war": unit("Russia", "Army"),
			"vie": unit("Austria", "Army"), "bud": unit("Austria", "Army")},
		orders: map[string][][]string{
			"Russia":  {{"gal", "Hold"}, {"war", "Support", "vie", "gal"}},
			"Austria": {{"vie", "Move", "gal"}, {"bud", "Support", "vie", "gal"}},
		},
		want: map[string]string{
			"strengths": `[{"from":"vie","to":"gal","nation":"Austria","attack":2,"prevent":3,"supports":["bud"],
				"notCounted":[{"at":"war","reason":"wouldDislodgeOwn"}]}]`,
			"holds": `[{"province":"gal","nation":"Russia","hold":1,"supports":[]}]`,
			"supports": `[{"at":"bud","nation":"Austria","unit":"vie","to":"gal","result":"counted"},
				{"at":"war","nation":"Russia","unit":"vie","to":"gal","result":"notCounted","reason":"wouldDislodgeOwn"}]`,
		},
	})
}

func TestStrengthsCutSupport(t *testing.T) {
	checkStrengthCase(t, strengthCase{
		name: "cut", human: "Italy",
		units: map[string]any{"ven": unit("Italy", "Army"), "rom": unit("Italy", "Army"), "tus": unit("France", "Army"),
			"tri": unit("Austria", "Army"), "tyr": unit("Austria", "Army")},
		orders: map[string][][]string{
			"Italy":   {{"ven", "Hold"}, {"rom", "Support", "ven", "ven"}},
			"France":  {{"tus", "Move", "rom"}},
			"Austria": {{"tri", "Move", "ven"}, {"tyr", "Support", "tri", "ven"}},
		},
		want: map[string]string{
			"strengths": `[{"from":"tri","to":"ven","nation":"Austria","attack":2,"prevent":2,"supports":["tyr"]},
				{"from":"tus","to":"rom","nation":"France","attack":1,"prevent":1,"supports":[]}]`,
			"holds": `[{"province":"rom","nation":"Italy","hold":1,"supports":[]},
				{"province":"ven","nation":"Italy","hold":1,"supports":[]}]`,
			"supports": `[{"at":"rom","nation":"Italy","unit":"ven","result":"cut","by":"tus"},
				{"at":"tyr","nation":"Austria","unit":"tri","to":"ven","result":"counted"}]`,
		},
	})
}

// A convoyed army cuts a support like any attack.
func TestStrengthsConvoyedArmyCutsSupport(t *testing.T) {
	checkStrengthCase(t, strengthCase{
		name: "convoy-cut", human: "England",
		units: map[string]any{"lon": unit("England", "Army"), "nth": unit("England", "Fleet"),
			"bel": unit("France", "Army"), "pic": unit("France", "Army"), "mun": unit("Germany", "Army")},
		orders: map[string][][]string{
			"England": {{"lon", "Move", "bel"}, {"nth", "Convoy", "lon", "bel"}},
			"France":  {{"pic", "Move", "bur"}, {"bel", "Support", "pic", "bur"}},
			"Germany": {{"mun", "Move", "bur"}},
		},
		want: map[string]string{
			"supports": `[{"at":"bel","nation":"France","unit":"pic","to":"bur","result":"cut","by":"lon"}]`,
		},
	})
}

// An army convoyed only through the fleet a support is aimed at does not cut it (godip
// orders/support.go; DATC 6.F.11/6.G-style convoy through the attacked area).
func TestStrengthsConvoyThroughTheTargetDoesNotCut(t *testing.T) {
	checkStrengthCase(t, strengthCase{
		name: "convoy-through", human: "England",
		units: map[string]any{"lon": unit("England", "Army"), "nth": unit("England", "Fleet"),
			"hel": unit("Germany", "Fleet"), "hol": unit("Germany", "Fleet")},
		orders: map[string][][]string{
			"England": {{"lon", "Move", "hol"}, {"nth", "Convoy", "lon", "hol"}},
			"Germany": {{"hel", "Move", "nth"}, {"hol", "Support", "hel", "nth"}},
		},
		want: map[string]string{
			"supports": `[{"at":"hol","nation":"Germany","unit":"hel","to":"nth","result":"counted",
				"notCutBy":[{"from":"lon","reason":"convoyThroughTarget"}]}]`,
			"holds": `[{"province":"hol","nation":"Germany","hold":1,"supports":[]},
				{"province":"nth","nation":"England","hold":1,"supports":[]}]`,
		},
	})
}

// No Movement fields outside Movement phases, and the lists are always present: a bot's
// unit is dislodged, so the same Advance also resolves the Retreat phase.
func TestStrengthsEmptyOutsideMovement(t *testing.T) {
	id, _ := crafted(t, func(save map[string]any) {
		save["human"] = "England"
		save["units"] = map[string]any{"lon": unit("England", "Army"), "vie": unit("Austria", "Army"),
			"boh": unit("Russia", "Army"), "tyr": unit("Russia", "Army")}
	})
	submit(t, id, "England", [][]string{{"lon", "Hold"}})
	submit(t, id, "Austria", [][]string{{"vie", "Hold"}})
	submit(t, id, "Russia", [][]string{{"boh", "Move", "vie"}, {"tyr", "Support", "boh", "vie"}})
	others := 0
	for _, p := range list(callObj(t, "Advance", id)["phases"]) {
		rep := p.(map[string]any)
		for _, k := range []string{"strengths", "holds", "supports"} {
			if rep[k] == nil {
				t.Fatalf("%s missing from %v", k, rep["phase"])
			}
			if rep["phase"].(map[string]any)["type"] != "Movement" && len(list(rep[k])) > 0 {
				t.Fatalf("%s not empty in %v", k, rep["phase"])
			}
		}
		if rep["phase"].(map[string]any)["type"] != "Movement" {
			others++
		}
	}
	if others == 0 {
		t.Fatal("the Advance resolved no phase other than Movement")
	}
}

// DATC 6.F.17 (Pandin's extended paradox): godip settles the cycle with its backup rule (the convoy
// fails by ErrConvoyParadox), so the card must not show numbers for the convoyed attack.
func TestStrengthsConvoyParadoxIsUncertain(t *testing.T) {
	rep := movementReport(t, strengthCase{human: "England",
		units: map[string]any{"lon": unit("England", "Fleet"), "wal": unit("England", "Fleet"),
			"bre": unit("France", "Army"), "eng": unit("France", "Fleet"), "yor": unit("France", "Fleet"),
			"nth": unit("Germany", "Fleet"), "bel": unit("Germany", "Fleet")},
		orders: map[string][][]string{
			"England": {{"lon", "Support", "wal", "eng"}, {"wal", "Move", "eng"}},
			"France":  {{"bre", "Move", "lon"}, {"eng", "Convoy", "bre", "lon"}, {"yor", "Support", "bre", "lon"}},
			"Germany": {{"nth", "Support", "bel", "eng"}, {"bel", "Move", "eng"}},
		}})
	found := false
	for _, s := range list(rep["strengths"]) {
		m := s.(map[string]any)
		if m["from"] == "bre" {
			found = true
			if m["uncertain"] != true {
				t.Fatalf("convoyed attack in a paradox is not marked uncertain: %v", m)
			}
		}
	}
	if !found {
		t.Fatal("no strength row for the convoyed attack bre-lon")
	}
}

// A convoyed move is never in a head-on battle (DATC 6.G.4-style): the unit leaving its
// target into its origin does not take away its prevent strength, so it still stops den.
func TestStrengthsConvoyedMoveKeepsPreventAgainstSwap(t *testing.T) {
	checkStrengthCase(t, strengthCase{
		name: "convoy-prevent", human: "England",
		units: map[string]any{"nwy": unit("England", "Army"), "ska": unit("England", "Fleet"),
			"swe": unit("Russia", "Army"), "fin": unit("Russia", "Army"), "den": unit("Germany", "Army")},
		orders: map[string][][]string{
			"England": {{"nwy", "MoveViaConvoy", "swe"}, {"ska", "Convoy", "nwy", "swe"}},
			"Russia":  {{"swe", "Move", "nwy"}, {"fin", "Support", "swe", "nwy"}},
			"Germany": {{"den", "Move", "swe"}},
		},
		want: map[string]string{
			"strengths": `[{"from":"den","to":"swe","nation":"Germany","attack":1,"prevent":1,"supports":[]},
				{"from":"nwy","to":"swe","nation":"England","attack":1,"prevent":1,"supports":[]},
				{"from":"swe","to":"nwy","nation":"Russia","attack":2,"prevent":2,"supports":["fin"]}]`,
		},
	})
}

func TestStrengthsDislodgedAndUnmatchedSupports(t *testing.T) {
	checkStrengthCase(t, strengthCase{
		name: "dislodged-support", human: "England",
		units: map[string]any{"vie": unit("Austria", "Army"), "bud": unit("Austria", "Army"),
			"boh": unit("Russia", "Army"), "tyr": unit("Russia", "Army"), "sil": unit("Russia", "Army")},
		orders: map[string][][]string{
			"Austria": {{"vie", "Support", "bud", "gal"}, {"bud", "Move", "gal"}},
			"Russia":  {{"boh", "Move", "vie"}, {"tyr", "Support", "boh", "vie"}, {"sil", "Support", "boh", "boh"}},
		},
		want: map[string]string{
			"supports": `[{"at":"sil","nation":"Russia","unit":"boh","result":"notMatched"},
				{"at":"tyr","nation":"Russia","unit":"boh","to":"vie","result":"counted"},
				{"at":"vie","nation":"Austria","unit":"bud","to":"gal","result":"dislodged","by":"boh"}]`,
		},
	})
}

// Attacks that do not cut: from the support's target (DATC 6.D.15-style) and by the
// supporter's own nation; a convoyed army whose convoy failed (DATC 6.F.5-style) neither cuts
// nor has any strength.
func TestStrengthsAttacksThatDoNotCut(t *testing.T) {
	checkStrengthCase(t, strengthCase{
		name: "not-cut", human: "England",
		units: map[string]any{"pic": unit("France", "Army"), "bur": unit("France", "Army"), "par": unit("France", "Army"),
			"hol": unit("France", "Army"), "bel": unit("England", "Army"), "lon": unit("England", "Army"), "nth": unit("England", "Fleet"),
			"hel": unit("Germany", "Fleet"), "den": unit("Germany", "Fleet")},
		orders: map[string][][]string{
			"France":  {{"pic", "Move", "bel"}, {"bur", "Support", "pic", "bel"}, {"par", "Move", "bur"}, {"hol", "Support", "pic", "bel"}},
			"England": {{"bel", "Move", "bur"}, {"lon", "MoveViaConvoy", "hol"}, {"nth", "Convoy", "lon", "hol"}},
			"Germany": {{"hel", "Move", "nth"}, {"den", "Support", "hel", "nth"}},
		},
		want: map[string]string{
			"supports": `[{"at":"bur","nation":"France","unit":"pic","to":"bel","result":"counted",
				"notCutBy":[{"from":"bel","reason":"fromTarget"},{"from":"par","reason":"sameNation"}]},
				{"at":"den","nation":"Germany","unit":"hel","to":"nth","result":"counted"},
				{"at":"hol","nation":"France","unit":"pic","to":"bel","result":"counted",
				"notCutBy":[{"from":"lon","reason":"convoyFailed"}]}]`,
		},
		wantRow: map[string]string{"lon": `{"from":"lon","to":"hol","nation":"England","attack":0,"prevent":0,"supports":[]}`},
	})
}

// DATC 6.G.1: two units swap places by convoy; neither move is a head-on battle.
func TestStrengthsSwapByConvoyIsNotHeadOn(t *testing.T) {
	checkStrengthCase(t, strengthCase{
		name: "6.G.1", human: "England",
		units: map[string]any{"nwy": unit("England", "Army"), "ska": unit("England", "Fleet"), "swe": unit("Russia", "Army")},
		orders: map[string][][]string{
			"England": {{"nwy", "Move", "swe"}, {"ska", "Convoy", "nwy", "swe"}},
			"Russia":  {{"swe", "Move", "nwy"}},
		},
		want: map[string]string{
			"strengths": `[{"from":"nwy","to":"swe","nation":"England","attack":1,"prevent":1,"supports":[]},
				{"from":"swe","to":"nwy","nation":"Russia","attack":1,"prevent":1,"supports":[]}]`,
		},
	})
}
