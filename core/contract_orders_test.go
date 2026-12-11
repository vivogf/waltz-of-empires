package core_test

import (
	"reflect"
	"regexp"
	"strings"
	"testing"
)

// VAL-CORE-016
func TestLegalOrdersEnglandSpring1901(t *testing.T) {
	id, _ := newGame(t, gameCfg(1, "England"))
	out := mustCall(t, "LegalOrders", id, "England")
	isCanonical(t, out)
	if again := mustCall(t, "LegalOrders", id, "England"); again != out {
		t.Fatal("second LegalOrders call differs")
	}
	lo := obj(t, out)
	if got := keys(lo); !reflect.DeepEqual(got, []string{"maxOrders", "mustDisband", "nation", "phase", "tree"}) {
		t.Fatalf("keys %v", got)
	}
	if lo["maxOrders"].(float64) != 3 || lo["mustDisband"].(float64) != 0 {
		t.Fatalf("maxOrders %v mustDisband %v", lo["maxOrders"], lo["mustDisband"])
	}
	tree := lo["tree"].(map[string]any)
	if got := keys(tree); !reflect.DeepEqual(got, []string{"edi", "lon", "lvp"}) {
		t.Fatalf("roots %v", got)
	}
	lon := tree["lon"].(map[string]any)
	if got := keys(lon); !reflect.DeepEqual(got, []string{"Hold", "Move", "Support"}) {
		t.Fatalf("lon %v", got)
	}
	if got := keys(lon["Move"].(map[string]any)); !reflect.DeepEqual(got, []string{"eng", "nth", "wal", "yor"}) {
		t.Fatalf("lon Move %v", got)
	}
	wantSupport := `{"bre":{"eng":{}},"edi":{"nth":{},"yor":{}},"lvp":{"wal":{},"yor":{}}}`
	if got := toJSON(t, lon["Support"]); got != wantSupport {
		t.Fatalf("lon Support %s", got)
	}
	if strings.Contains(toJSON(t, tree), `"Type"`) || strings.Contains(toJSON(t, tree), `"Next"`) || strings.Contains(toJSON(t, tree), `"Filter"`) {
		t.Fatal("tree contains godip wrapper keys")
	}
}

// VAL-CORE-017
func TestEveryPathAcceptedSpring1901(t *testing.T) {
	types := map[string]bool{"Hold": true, "Move": true, "MoveViaConvoy": true, "Support": true, "Convoy": true}
	for _, n := range classicalNations {
		id, _ := newGame(t, gameCfg(1, n))
		paths := treePaths(legalTree(t, id, n))
		if len(paths) == 0 {
			t.Fatalf("%s: no paths", n)
		}
		for _, p := range paths {
			if !types[p[1]] {
				t.Fatalf("%s: path %v has order type %s", n, p, p[1])
			}
			res := submit(t, id, n, [][]string{p})
			if res["accepted"].(float64) != 1 || !list(res["results"])[0].(map[string]any)["ok"].(bool) {
				t.Fatalf("%s: path %v rejected: %v", n, p, res)
			}
		}
	}
}

// VAL-CORE-019
func TestSubmitRejectsNonPaths(t *testing.T) {
	id, _ := newGame(t, gameCfg(1, "England"))
	orders := [][]string{{"lon", "Move", "nth"}, {"edi", "Move", "lon"}, {"par", "Move", "bur"}, {"xyz", "Hold"}, {"lon", "Hold", "nth"}, {"lvp", "Move"}, {"lvp", "Move", "wal"}}
	res := submit(t, id, "England", orders)
	results := list(res["results"])
	if len(results) != 7 {
		t.Fatalf("%d results", len(results))
	}
	code := regexp.MustCompile(`^[^:\s]+: .+`)
	for i, r := range results {
		e := r.(map[string]any)
		if !reflect.DeepEqual(tokens(e["order"]), orders[i]) {
			t.Fatalf("result %d echoes %v", i, e["order"])
		}
		wantOK := i == 0 || i == 6
		if e["ok"].(bool) != wantOK {
			t.Fatalf("result %d ok=%v", i, e["ok"])
		}
		if !wantOK && !code.MatchString(e["error"].(string)) {
			t.Fatalf("result %d error %q", i, e["error"])
		}
	}
	if res["accepted"].(float64) != 2 {
		t.Fatalf("accepted %v", res["accepted"])
	}
	st := callObj(t, "State", id)
	if got := toJSON(t, st["pendingOrders"].(map[string]any)["England"]); got != `[["lon","Move","nth"],["lvp","Move","wal"]]` {
		t.Fatalf("pending %s", got)
	}
}

// VAL-CORE-020
func TestSubmitReplacesPending(t *testing.T) {
	id, _ := newGame(t, gameCfg(1, "England"))
	submit(t, id, "England", [][]string{{"lon", "Move", "nth"}})
	submit(t, id, "England", [][]string{{"edi", "Hold"}})
	if got := toJSON(t, callObj(t, "State", id)["pendingOrders"]); got != `{"England":[["edi","Hold"]]}` {
		t.Fatalf("pending %s", got)
	}
	submit(t, id, "England", nil)
	if got := toJSON(t, callObj(t, "State", id)["pendingOrders"]); got != `{}` {
		t.Fatalf("pending after empty submit %s", got)
	}
}

func TestSubmitErrors(t *testing.T) {
	id, _ := newGame(t, gameCfg(1, "England"))
	for _, c := range []struct{ game, nation, orders, prefix string }{
		{"g999999", "England", `{"orders":[]}`, "unknown_game: "},
		{id, "Narnia", `{"orders":[]}`, "unknown_nation: "},
		{id, "England", `[1]`, "bad_json: "},
		{id, "England", `{"orders":[[1]]}`, "bad_json: "},
		{id, "England", `{}`, "bad_json: "},
	} {
		if _, err := calls["Submit"](c.game, c.nation, c.orders); err == nil || !strings.HasPrefix(err.Error(), c.prefix) {
			t.Fatalf("Submit(%s,%s,%s): %v, want %s", c.game, c.nation, c.orders, err, c.prefix)
		}
	}
	if _, err := calls["LegalOrders"](id, "Narnia"); err == nil || !strings.HasPrefix(err.Error(), "unknown_nation: ") {
		t.Fatalf("LegalOrders unknown nation: %v", err)
	}
	if _, err := calls["Advance"]("g999999"); err == nil || !strings.HasPrefix(err.Error(), "unknown_game: ") {
		t.Fatalf("Advance unknown game: %v", err)
	}
	res := submit(t, id, "England", [][]string{{"lon", "Move", "nth"}, {"lon", "Hold"}})
	if e := list(res["results"])[1].(map[string]any)["error"].(string); !strings.HasPrefix(e, "duplicate_order: ") {
		t.Fatalf("second order for lon: %q", e)
	}
}

// VAL-CORE-021
func TestAdvanceAppliesHumanOrders(t *testing.T) {
	id, _ := newGame(t, gameCfg(1, "England"))
	submit(t, id, "England", [][]string{{"lon", "Move", "nth"}, {"edi", "Move", "nrg"}})
	res := callObj(t, "Advance", id)
	first := list(res["phases"])[0].(map[string]any)
	if got := phaseStr(first["phase"]); got != "Spring 1901 Movement" {
		t.Fatalf("first report %s", got)
	}
	found := 0
	for _, o := range list(first["orders"]) {
		e := o.(map[string]any)
		ord := strings.Join(tokens(e["order"]), " ")
		if e["nation"] == "England" && (ord == "lon Move nth" || ord == "edi Move nrg") {
			if e["result"] != "success" {
				t.Fatalf("%s: %v", ord, e["result"])
			}
			found++
		}
		if ord == "lvp Hold" && e["result"] != "success" {
			t.Fatalf("lvp default hold: %v", e)
		}
	}
	if found != 2 {
		t.Fatalf("found %d English orders", found)
	}
	if got := nationUnits(res["state"].(map[string]any), "England"); !reflect.DeepEqual(got, []string{"A lvp", "F nrg", "F nth"}) {
		t.Fatalf("England units %v", got)
	}
}

// VAL-CORE-022 part 1
func TestAdvanceAutoResolvesEmptyPhases(t *testing.T) {
	id, _ := newGame(t, gameCfg(1, "England"))
	res := callObj(t, "Advance", id)
	var got []string
	for _, r := range list(res["phases"]) {
		got = append(got, phaseStr(r.(map[string]any)["phase"]))
	}
	if !reflect.DeepEqual(got, []string{"Spring 1901 Movement", "Spring 1901 Retreat"}) {
		t.Fatalf("phases %v", got)
	}
	if p := phaseStr(res["state"].(map[string]any)["phase"]); p != "Fall 1901 Movement" {
		t.Fatalf("state phase %s", p)
	}
}

var reportKeys = []string{"botThinkMs", "bounces", "built", "disbanded", "dislodged", "holds", "moves", "orders", "phase", "retreats", "scChanges", "strengths", "supports"}

var results = map[string]bool{"success": true, "bounce": true, "supportCut": true, "convoyFailed": true, "dislodged": true, "invalid": true, "void": true}

var cycle = []string{"Spring Movement", "Spring Retreat", "Fall Movement", "Fall Retreat", "Fall Adjustment"}

// VAL-CORE-023
func TestPhaseReportsShapeAndCoverage(t *testing.T) {
	id, st := newGame(t, gameCfg(1, "England"))
	steps := loopL(t, id, st, nil)
	var joined []map[string]any
	for _, s := range steps {
		for _, r := range s.phases {
			joined = append(joined, r.(map[string]any))
		}
	}
	finished := steps[len(steps)-1].after["finished"].(bool)
	if !finished && len(joined) != 25 {
		t.Fatalf("%d phases, want 25", len(joined))
	}
	for i, r := range joined {
		if got := keys(r); !reflect.DeepEqual(got, reportKeys) {
			t.Fatalf("report keys %v", got)
		}
		y, s, ty := phaseOf(r["phase"])
		if want := cycle[i%5]; s+" "+ty != want || y != 1901+i/5 {
			t.Fatalf("report %d is %d %s %s, want %d %s", i, y, s, ty, 1901+i/5, want)
		}
		for _, o := range list(r["orders"]) {
			if res := o.(map[string]any)["result"].(string); !results[res] {
				t.Fatalf("result %q", res)
			}
		}
		think := r["botThinkMs"].(map[string]any)
		if _, ok := think["England"]; ok {
			t.Fatal("botThinkMs has the human")
		}
		if ty == "Movement" {
			if len(think) != 6 {
				t.Fatalf("%s: botThinkMs %v", phaseStr(r["phase"]), think)
			}
			for n, v := range think {
				if f, ok := v.(float64); !ok || f < 0 || f != float64(int64(f)) {
					t.Fatalf("botThinkMs[%s] = %v", n, v)
				}
			}
		}
	}
	if strings.Contains(mustCall(t, "Save", id), "botThinkMs") {
		t.Fatal("Save contains botThinkMs")
	}
}

// VAL-CORE-025
func TestBuildsCappedAtBalance(t *testing.T) {
	id, _ := crafted(t, func(s map[string]any) {
		s["phase"] = phaseObj(1901, "Fall", "Adjustment")
		units := s["units"].(map[string]any)
		delete(units, "lon")
		delete(units, "edi")
		delete(units, "lvp")
		units["nth"], units["yor"], units["wal"] = unit("England", "Fleet"), unit("England", "Army"), unit("England", "Army")
		s["supplyCenters"].(map[string]any)["nwy"] = "England"
	})
	lo := callObj(t, "LegalOrders", id, "England")
	if lo["maxOrders"].(float64) != 1 || lo["mustDisband"].(float64) != 0 {
		t.Fatalf("maxOrders %v mustDisband %v", lo["maxOrders"], lo["mustDisband"])
	}
	tree := lo["tree"].(map[string]any)
	if got := keys(tree); !reflect.DeepEqual(got, []string{"edi", "lon", "lvp"}) {
		t.Fatalf("roots %v", got)
	}
	for _, p := range treePaths(tree) {
		if r := submit(t, id, "England", [][]string{p}); r["accepted"].(float64) != 1 {
			t.Fatalf("path %v rejected", p)
		}
	}
	res := submit(t, id, "England", [][]string{{"lon", "Build", "Fleet"}, {"edi", "Build", "Army"}})
	r := list(res["results"])
	if !r[0].(map[string]any)["ok"].(bool) || r[1].(map[string]any)["ok"].(bool) || res["accepted"].(float64) != 1 {
		t.Fatalf("submit %v", res)
	}
	if e := r[1].(map[string]any)["error"].(string); !strings.HasPrefix(e, "too_many_builds: ") {
		t.Fatalf("error %q", e)
	}
	adv := callObj(t, "Advance", id)
	if got := nationUnits(adv["state"].(map[string]any), "England"); len(got) != 4 {
		t.Fatalf("England units %v", got)
	}
}

// VAL-CORE-026
func TestDisbandsCappedAtRequired(t *testing.T) {
	id, _ := crafted(t, func(s map[string]any) {
		s["phase"] = phaseObj(1901, "Fall", "Adjustment")
		units := s["units"].(map[string]any)
		delete(units, "lon")
		delete(units, "edi")
		delete(units, "lvp")
		units["nth"], units["yor"], units["wal"] = unit("England", "Fleet"), unit("England", "Army"), unit("England", "Army")
		delete(s["supplyCenters"].(map[string]any), "lvp")
	})
	lo := callObj(t, "LegalOrders", id, "England")
	if lo["mustDisband"].(float64) != 1 {
		t.Fatalf("mustDisband %v", lo["mustDisband"])
	}
	tree := lo["tree"].(map[string]any)
	if got := keys(tree); !reflect.DeepEqual(got, []string{"nth", "wal", "yor"}) {
		t.Fatalf("roots %v", got)
	}
	for _, root := range keys(tree) {
		if _, ok := tree[root].(map[string]any)["Disband"]; !ok {
			t.Fatalf("%s has no Disband", root)
		}
	}
	for _, p := range treePaths(tree) {
		if r := submit(t, id, "England", [][]string{p}); r["accepted"].(float64) != 1 {
			t.Fatalf("path %v rejected", p)
		}
	}
	res := submit(t, id, "England", [][]string{{"nth", "Disband"}, {"wal", "Disband"}})
	r := list(res["results"])
	if !r[0].(map[string]any)["ok"].(bool) || r[1].(map[string]any)["ok"].(bool) || res["accepted"].(float64) != 1 {
		t.Fatalf("submit %v", res)
	}
	adv := callObj(t, "Advance", id)
	if got := nationUnits(adv["state"].(map[string]any), "England"); !reflect.DeepEqual(got, []string{"A wal", "A yor"}) {
		t.Fatalf("England units %v", got)
	}
}

// VAL-CORE-028 part 1
func TestControlAtStart(t *testing.T) {
	_, st := newGame(t, gameCfg(1, "England"))
	control := st["control"].(map[string]any)
	want := map[string]string{"wal": "England", "yor": "England", "cly": "England", "pic": "France", "ruh": "Germany", "tus": "Italy", "apu": "Italy", "ukr": "Russia", "lvn": "Russia", "syr": "Turkey"}
	for p, n := range want {
		if control[p] != n {
			t.Fatalf("control[%s] = %v, want %s", p, control[p], n)
		}
	}
	for _, sea := range classicalSeas {
		if _, ok := control[sea]; ok {
			t.Fatalf("sea %s is controlled", sea)
		}
	}
	scs := st["supplyCenters"].(map[string]any)
	if len(scs) != 22 {
		t.Fatalf("%d owned SCs", len(scs))
	}
	for p, n := range scs {
		if control[p] != n {
			t.Fatalf("control[%s] = %v, SC owner %v", p, control[p], n)
		}
	}
}
