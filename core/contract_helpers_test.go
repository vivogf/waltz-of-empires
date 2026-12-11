package core_test

import (
	"encoding/json"
	"fmt"
	"reflect"
	"sort"
	"strings"
	"testing"

	"greatpowers/core"
)

// Helpers for the order/advance contract tests. Everything goes through JSON strings.

func init() {
	calls["LegalOrders"] = func(a ...string) (string, error) { return core.LegalOrders(a[0], a[1]) }
	calls["Submit"] = func(a ...string) (string, error) { return core.Submit(a[0], a[1], a[2]) }
	calls["Advance"] = func(a ...string) (string, error) { return core.Advance(a[0]) }
	calls["Save"] = func(a ...string) (string, error) { return core.Save(a[0]) }
	calls["Load"] = func(a ...string) (string, error) { return core.Load(a[0]) }
}

var classicalNations = []string{"Austria", "England", "France", "Germany", "Italy", "Russia", "Turkey"}

var classicalSeas = []string{"adr", "aeg", "bal", "bar", "bla", "bot", "eas", "eng", "gol", "hel", "ion", "iri", "mid", "nat", "nrg", "nth", "ska", "tys", "wes"}

func callObj(t *testing.T, name string, args ...string) map[string]any {
	t.Helper()
	return obj(t, mustCall(t, name, args...))
}

func newGame(t *testing.T, cfg string) (string, map[string]any) {
	t.Helper()
	res := callObj(t, "NewGame", cfg)
	return res["gameId"].(string), res["state"].(map[string]any)
}

func gameCfg(seed int, human string) string {
	return fmt.Sprintf(`{"variant":"classical","seed":%d,"human":%q,"botLevel":"random"}`, seed, human)
}

func toJSON(t *testing.T, v any) string {
	t.Helper()
	raw, err := json.Marshal(v)
	if err != nil {
		t.Fatal(err)
	}
	return string(raw)
}

// treePaths lists all root-to-leaf key lists of an OrderTree in sorted order.
func treePaths(tree map[string]any) [][]string {
	var res [][]string
	var walk func(n map[string]any, prefix []string)
	walk = func(n map[string]any, prefix []string) {
		if len(n) == 0 {
			if len(prefix) > 0 {
				res = append(res, append([]string(nil), prefix...))
			}
			return
		}
		for _, k := range keys(n) {
			walk(n[k].(map[string]any), append(prefix, k))
		}
	}
	walk(tree, nil)
	return res
}

func legalTree(t *testing.T, id, nation string) map[string]any {
	t.Helper()
	return callObj(t, "LegalOrders", id, nation)["tree"].(map[string]any)
}

func submit(t *testing.T, id, nation string, orders [][]string) map[string]any {
	t.Helper()
	if orders == nil {
		orders = [][]string{}
	}
	return callObj(t, "Submit", id, nation, toJSON(t, map[string]any{"orders": orders}))
}

func phaseOf(v any) (int, string, string) {
	p := v.(map[string]any)
	return int(p["year"].(float64)), p["season"].(string), p["type"].(string)
}

func phaseStr(v any) string {
	y, s, ty := phaseOf(v)
	return fmt.Sprintf("%s %d %s", s, y, ty)
}

func list(v any) []any {
	if v == nil {
		return nil
	}
	return v.([]any)
}

func tokens(v any) []string {
	var res []string
	for _, x := range v.([]any) {
		res = append(res, x.(string))
	}
	return res
}

// step is one Advance call of Loop L.
type step struct {
	before map[string]any
	phases []any
	after  map[string]any
}

// loopL calls Advance until the game is finished, the year passes 1905 or 200 calls. atStop
// runs before each call with the current state.
func loopL(t *testing.T, id string, start map[string]any, atStop func(st map[string]any)) []step {
	t.Helper()
	st := start
	var steps []step
	for i := 0; i < 200; i++ {
		if st["finished"].(bool) {
			break
		}
		if y, _, _ := phaseOf(st["phase"]); y > 1905 {
			break
		}
		if atStop != nil {
			atStop(st)
		}
		res := callObj(t, "Advance", id)
		after := res["state"].(map[string]any)
		steps = append(steps, step{before: st, phases: list(res["phases"]), after: after})
		st = after
	}
	return steps
}

type unitKey struct{ Province, Nation, Type string }

func unitSet(v any) map[unitKey]bool {
	res := map[unitKey]bool{}
	for _, x := range list(v) {
		u := x.(map[string]any)
		res[unitKey{u["province"].(string), u["nation"].(string), u["type"].(string)}] = true
	}
	return res
}

func base(p string) string {
	return strings.SplitN(p, "/", 2)[0]
}

// replay applies a call's PhaseReports to the state before the call and returns units,
// dislodged units and SC owners, to compare with the returned state.
func replay(t *testing.T, s step) (map[string]unitKey, map[string]unitKey, map[string]string) {
	t.Helper()
	units := map[string]unitKey{}
	for u := range unitSet(s.before["units"]) {
		units[u.Province] = u
	}
	disl := map[string]unitKey{}
	for _, x := range list(s.before["dislodged"]) {
		u := x.(map[string]any)
		disl[u["province"].(string)] = unitKey{u["province"].(string), u["nation"].(string), u["type"].(string)}
	}
	scs := map[string]string{}
	for p, n := range s.before["supplyCenters"].(map[string]any) {
		scs[p] = n.(string)
	}
	for _, r := range s.phases {
		rep := r.(map[string]any)
		_, _, typ := phaseOf(rep["phase"])
		switch typ {
		case "Movement":
			for _, x := range list(rep["dislodged"]) {
				d := x.(map[string]any)
				p := d["province"].(string)
				u, ok := units[p]
				if !ok {
					t.Fatalf("%s: dislodged %s is not a unit before", phaseStr(rep["phase"]), p)
				}
				delete(units, p)
				disl[p] = u
			}
			// Dislodged units with no retreat are in dislodged and disbanded.
			for _, x := range list(rep["disbanded"]) {
				d := x.(map[string]any)
				delete(units, d["province"].(string))
				delete(disl, d["province"].(string))
			}
			moved := map[string]unitKey{}
			for _, x := range list(rep["moves"]) {
				m := x.(map[string]any)
				u, ok := units[m["from"].(string)]
				if !ok {
					t.Fatalf("%s: move from %s without unit", phaseStr(rep["phase"]), m["from"])
				}
				delete(units, m["from"].(string))
				u.Province = m["to"].(string)
				moved[u.Province] = u
			}
			for p, u := range moved {
				units[p] = u
			}
		case "Retreat":
			for _, x := range list(rep["retreats"]) {
				m := x.(map[string]any)
				u := disl[m["from"].(string)]
				delete(disl, m["from"].(string))
				u.Province = m["to"].(string)
				units[u.Province] = u
			}
			for _, x := range list(rep["disbanded"]) {
				delete(disl, x.(map[string]any)["province"].(string))
			}
			if len(disl) != 0 {
				t.Fatalf("%s: dislodged units left after retreat: %v", phaseStr(rep["phase"]), disl)
			}
		case "Adjustment":
			for _, x := range list(rep["disbanded"]) {
				delete(units, x.(map[string]any)["province"].(string))
			}
			for _, x := range list(rep["built"]) {
				b := x.(map[string]any)
				units[b["province"].(string)] = unitKey{b["province"].(string), b["nation"].(string), b["type"].(string)}
			}
		}
		for _, x := range list(rep["scChanges"]) {
			c := x.(map[string]any)
			if c["to"].(string) == "" {
				delete(scs, c["province"].(string))
			} else {
				scs[c["province"].(string)] = c["to"].(string)
			}
		}
	}
	return units, disl, scs
}

func checkReplay(t *testing.T, s step) {
	t.Helper()
	units, disl, scs := replay(t, s)
	got := map[string]unitKey{}
	for u := range unitSet(s.after["units"]) {
		got[u.Province] = u
	}
	if !reflect.DeepEqual(units, got) {
		t.Fatalf("after %s: replayed units %v != state units %v", phaseStr(s.before["phase"]), units, got)
	}
	gotD := map[string]unitKey{}
	for u := range unitSet(s.after["dislodged"]) {
		gotD[u.Province] = u
	}
	if len(disl)+len(gotD) > 0 && !reflect.DeepEqual(disl, gotD) {
		t.Fatalf("after %s: replayed dislodged %v != state %v", phaseStr(s.before["phase"]), disl, gotD)
	}
	gotSC := map[string]string{}
	for p, n := range s.after["supplyCenters"].(map[string]any) {
		gotSC[p] = n.(string)
	}
	if !reflect.DeepEqual(scs, gotSC) {
		t.Fatalf("after %s: replayed SCs %v != state %v", phaseStr(s.before["phase"]), scs, gotSC)
	}
}

// crafted loads a modified Save of a new seed-1 England game.
func crafted(t *testing.T, edit func(save map[string]any)) (string, map[string]any) {
	t.Helper()
	id, _ := newGame(t, gameCfg(1, "England"))
	save := callObj(t, "Save", id)
	edit(save)
	res := callObj(t, "Load", toJSON(t, save))
	return res["gameId"].(string), res["state"].(map[string]any)
}

func unit(nation, typ string) map[string]any {
	return map[string]any{"nation": nation, "type": typ}
}

func phaseObj(year int, season, typ string) map[string]any {
	return map[string]any{"year": year, "season": season, "type": typ}
}

func nationUnits(st map[string]any, nation string) []string {
	var res []string
	for u := range unitSet(st["units"]) {
		if u.Nation == nation {
			res = append(res, u.Type[:1]+" "+u.Province)
		}
	}
	sort.Strings(res)
	return res
}
