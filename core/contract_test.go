package core_test

import (
	"encoding/json"
	"flag"
	"os"
	"path/filepath"
	"reflect"
	"regexp"
	"sort"
	"strings"
	"testing"

	"greatpowers/core"
)

// These tests drive the exported functions with JSON strings only and read only JSON, so the
// same cases can check another engine implementing the contract.

var update = flag.Bool("update", false, "rewrite testdata/golden (TestGolden) or the exported fixtures (TestExportFixtures)")

type callFn func(args ...string) (string, error)

var calls = map[string]callFn{
	"Version":    func(a ...string) (string, error) { return core.Version() },
	"Variants":   func(a ...string) (string, error) { return core.Variants() },
	"NewGame":    func(a ...string) (string, error) { return core.NewGame(a[0]) },
	"State":      func(a ...string) (string, error) { return core.State(a[0]) },
	"DeleteGame": func(a ...string) (string, error) { return core.DeleteGame(a[0]) },
	"GraphJSON":  func(a ...string) (string, error) { return core.GraphJSON(a[0]) },
}

func obj(t *testing.T, s string) map[string]any {
	t.Helper()
	var m map[string]any
	if err := json.Unmarshal([]byte(s), &m); err != nil {
		t.Fatalf("not a JSON object: %v\n%s", err, s)
	}
	return m
}

func mustCall(t *testing.T, name string, args ...string) string {
	t.Helper()
	out, err := calls[name](args...)
	if err != nil {
		t.Fatalf("%s(%q): %v", name, args, err)
	}
	return out
}

func keys(m map[string]any) []string {
	ks := make([]string, 0, len(m))
	for k := range m {
		ks = append(ks, k)
	}
	sort.Strings(ks)
	return ks
}

func strs(v any) []string {
	var res []string
	for _, x := range v.([]any) {
		res = append(res, x.(string))
	}
	return res
}

// isCanonical checks that re-encoding the output (which sorts map keys) changes nothing.
func isCanonical(t *testing.T, s string) {
	t.Helper()
	var v any
	if err := json.Unmarshal([]byte(s), &v); err != nil {
		t.Fatal(err)
	}
	var buf strings.Builder
	enc := json.NewEncoder(&buf)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(v); err != nil {
		t.Fatal(err)
	}
	if strings.TrimRight(buf.String(), "\n") != s {
		t.Fatalf("output is not canonical (sorted keys, compact)")
	}
}

type goldenCase struct {
	Name string   `json:"name"`
	Call string   `json:"call"`
	Args []string `json:"args"`
}

func TestGolden(t *testing.T) {
	var cases []goldenCase
	readJSON(t, "testdata/contract/golden_cases.json", &cases)
	for _, c := range cases {
		t.Run(c.Name, func(t *testing.T) {
			out := mustCall(t, c.Call, c.Args...)
			isCanonical(t, out)
			again := mustCall(t, c.Call, c.Args...)
			if again != out {
				t.Fatal("second call is not byte-identical")
			}
			path := filepath.Join("testdata", "golden", c.Name+".json")
			if *update {
				if err := os.WriteFile(path, []byte(out+"\n"), 0o644); err != nil {
					t.Fatal(err)
				}
				return
			}
			want, err := os.ReadFile(path)
			if err != nil {
				t.Fatalf("%v (run with -update)", err)
			}
			if strings.TrimRight(string(want), "\n") != out {
				t.Fatalf("output differs from %s (run with -update after reviewing)", path)
			}
		})
	}
}

type errorCase struct {
	Name        string   `json:"name"`
	Call        string   `json:"call"`
	Args        []string `json:"args"`
	ErrorPrefix string   `json:"errorPrefix"`
}

var errorShape = regexp.MustCompile(`^[^:\s]+: .+`)

func TestErrors(t *testing.T) {
	var cases []errorCase
	readJSON(t, "testdata/contract/errors.json", &cases)
	for _, c := range cases {
		t.Run(c.Name, func(t *testing.T) {
			out, err := calls[c.Call](c.Args...)
			if err == nil {
				t.Fatalf("want error %q, got %s", c.ErrorPrefix, out)
			}
			if !errorShape.MatchString(err.Error()) || !strings.HasPrefix(err.Error(), c.ErrorPrefix) {
				t.Fatalf("error %q, want prefix %q and shape '<code>: <detail>'", err, c.ErrorPrefix)
			}
			if out != "" {
				t.Fatalf("output %q alongside error", out)
			}
		})
	}
	mustCall(t, "Version")
}

func readJSON(t *testing.T, path string, dst any) {
	t.Helper()
	b, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal(b, dst); err != nil {
		t.Fatalf("%s: %v", path, err)
	}
}

func TestVersion(t *testing.T) {
	v := obj(t, mustCall(t, "Version"))
	if got := keys(v); !reflect.DeepEqual(got, []string{"core", "godip", "saveFormat"}) {
		t.Fatalf("keys %v", got)
	}
	if !regexp.MustCompile(`^\d+\.\d+\.\d+$`).MatchString(v["core"].(string)) {
		t.Fatalf("core %v", v["core"])
	}
	if v["godip"] != "cd24442" || v["saveFormat"] != float64(1) {
		t.Fatalf("godip/saveFormat %v %v", v["godip"], v["saveFormat"])
	}
}

func TestVariants(t *testing.T) {
	out := obj(t, mustCall(t, "Variants"))
	list := out["variants"].([]any)
	required := []string{"adaptedBy", "attribution", "createdBy", "id", "inPicker", "lastYear", "name", "nations", "provinces", "rules", "soloSCs", "startPhase", "totalSCs"}
	byID := map[string]map[string]any{}
	var ids []string
	for _, x := range list {
		e := x.(map[string]any)
		id := e["id"].(string)
		if byID[id] != nil {
			t.Fatalf("duplicate id %s", id)
		}
		byID[id] = e
		ids = append(ids, id)
		for _, k := range required {
			if _, ok := e[k]; !ok {
				t.Fatalf("%s: missing %s", id, k)
			}
		}
		if _, ok := e["modeOf"]; ok && !strings.HasPrefix(id, "classical-") {
			t.Fatalf("%s: modeOf on a non-mode entry", id)
		}
		ns := strs(e["nations"])
		if !sort.StringsAreSorted(ns) {
			t.Fatalf("%s: nations not sorted %v", id, ns)
		}
	}
	// S0 registered classical and pure; S6 added the 11 new maps (VAL-VAR-013).
	if !reflect.DeepEqual(ids, shippedIDs) {
		t.Fatalf("ids %v", ids)
	}
	c := byID["classical"]
	if got := strs(c["nations"]); !reflect.DeepEqual(got, []string{"Austria", "England", "France", "Germany", "Italy", "Russia", "Turkey"}) {
		t.Fatalf("classical nations %v", got)
	}
	for k, want := range map[string]any{"soloSCs": 18.0, "totalSCs": 34.0, "provinces": 75.0, "lastYear": 1931.0, "inPicker": true} {
		if c[k] != want {
			t.Fatalf("classical %s = %v, want %v", k, c[k], want)
		}
	}
	if c["rules"] == "" {
		t.Fatal("classical rules empty")
	}
	if sp := c["startPhase"].(map[string]any); sp["year"] != 1901.0 || sp["season"] != "Spring" || sp["type"] != "Movement" {
		t.Fatalf("startPhase %v", sp)
	}
	p := byID["pure"]
	if len(strs(p["nations"])) != 7 || p["provinces"] != 7.0 || p["inPicker"] != false {
		t.Fatalf("pure %v", p)
	}
}

var classicalStartUnits = map[string]string{
	"edi": "England Fleet", "lvp": "England Army", "lon": "England Fleet",
	"bre": "France Fleet", "par": "France Army", "mar": "France Army",
	"kie": "Germany Fleet", "ber": "Germany Army", "mun": "Germany Army",
	"ven": "Italy Army", "rom": "Italy Army", "nap": "Italy Fleet",
	"tri": "Austria Fleet", "vie": "Austria Army", "bud": "Austria Army",
	"stp/sc": "Russia Fleet", "mos": "Russia Army", "war": "Russia Army", "sev": "Russia Fleet",
	"con": "Turkey Army", "smy": "Turkey Army", "ank": "Turkey Fleet",
}

func unitMap(t *testing.T, v any) map[string]string {
	t.Helper()
	res := map[string]string{}
	prev := ""
	for _, x := range v.([]any) {
		u := x.(map[string]any)
		p := u["province"].(string)
		if p <= prev {
			t.Fatalf("units not sorted by province at %s", p)
		}
		prev = p
		res[p] = u["nation"].(string) + " " + u["type"].(string)
	}
	return res
}

func TestNewGameClassicalStart(t *testing.T) {
	out := obj(t, mustCall(t, "NewGame", `{"variant":"classical","seed":1,"human":"England","botLevel":"random"}`))
	id, _ := out["gameId"].(string)
	if id == "" {
		t.Fatal("empty gameId")
	}
	st := out["state"].(map[string]any)
	types := map[string]string{
		"gameId": "string", "variant": "string", "seed": "float64", "human": "string", "phase": "map",
		"units": "slice", "dislodged": "slice", "supplyCenters": "map", "control": "map", "scCounts": "map",
		"adjustments": "map", "pendingOrders": "map", "winner": "string", "finished": "bool", "draw": "bool",
	}
	if len(st) != len(types) {
		t.Fatalf("state keys %v", keys(st))
	}
	for k, want := range types {
		got := reflect.TypeOf(st[k])
		if got == nil || !strings.HasPrefix(got.Kind().String(), want) {
			t.Fatalf("state.%s type %v, want %s", k, got, want)
		}
	}
	if st["gameId"] != id || st["variant"] != "classical" || st["seed"] != 1.0 || st["human"] != "England" {
		t.Fatalf("header %v %v %v %v", st["gameId"], st["variant"], st["seed"], st["human"])
	}
	if ph := st["phase"].(map[string]any); !reflect.DeepEqual(ph, map[string]any{"year": 1901.0, "season": "Spring", "type": "Movement"}) {
		t.Fatalf("phase %v", ph)
	}
	if got := unitMap(t, st["units"]); !reflect.DeepEqual(got, classicalStartUnits) {
		t.Fatalf("units %v", got)
	}
	if len(st["dislodged"].([]any)) != 0 {
		t.Fatal("dislodged not empty")
	}
	scs := st["supplyCenters"].(map[string]any)
	if len(scs) != 22 {
		t.Fatalf("%d supply centres, want 22", len(scs))
	}
	for p, n := range scs {
		if n == "" {
			t.Fatalf("empty owner at %s", p)
		}
	}
	for n, c := range st["scCounts"].(map[string]any) {
		want := 3.0
		if n == "Russia" {
			want = 4
		}
		if c != want {
			t.Fatalf("scCounts[%s] = %v", n, c)
		}
	}
	if st["winner"] != "" || st["finished"] != false || st["draw"] != false {
		t.Fatal("game already over")
	}
	ctl := st["control"].(map[string]any)
	for p, want := range map[string]any{"lon": "England", "wal": "England", "yor": "England", "pic": "France", "ruh": "Germany"} {
		if ctl[p] != want {
			t.Fatalf("control[%s] = %v, want %v", p, ctl[p], want)
		}
	}
	for _, sea := range []string{"nth", "eng", "bla"} {
		if _, ok := ctl[sea]; ok {
			t.Fatalf("sea %s is controlled", sea)
		}
	}
	for _, neutral := range []string{"bel", "boh"} {
		if _, ok := ctl[neutral]; ok {
			t.Fatalf("%s should be neutral, got %v", neutral, ctl[neutral])
		}
	}
	if again := obj(t, mustCall(t, "State", id)); !reflect.DeepEqual(again, st) {
		t.Fatal("State differs from NewGame state")
	}
}

func TestNewGameDefaultsAndPure(t *testing.T) {
	mustCall(t, "NewGame", `{"variant":"classical","seed":1,"human":"England"}`)
	out := obj(t, mustCall(t, "NewGame", `{"variant":"pure","seed":5,"human":"","botLevels":{"France":"hard"}}`))
	st := out["state"].(map[string]any)
	if len(st["units"].([]any)) != 7 || len(st["supplyCenters"].(map[string]any)) != 7 {
		t.Fatalf("pure start %v", st)
	}
}

func TestDeleteGame(t *testing.T) {
	id := obj(t, mustCall(t, "NewGame", `{"variant":"classical","seed":3,"human":""}`))["gameId"].(string)
	if out := mustCall(t, "DeleteGame", id); out != "{}" {
		t.Fatalf("DeleteGame = %s", out)
	}
	if _, err := core.State(id); err == nil || !strings.HasPrefix(err.Error(), "unknown_game: ") {
		t.Fatalf("State after delete: %v", err)
	}
	if _, err := core.DeleteGame(id); err == nil {
		t.Fatal("second delete succeeded")
	}
}

func TestGameIDsUnique(t *testing.T) {
	seen := map[string]bool{}
	for i := 0; i < 5; i++ {
		id := obj(t, mustCall(t, "NewGame", `{"variant":"pure","seed":1}`))["gameId"].(string)
		if seen[id] {
			t.Fatalf("gameId %s reused", id)
		}
		seen[id] = true
	}
}

func TestGraphJSONClassical(t *testing.T) {
	g := obj(t, mustCall(t, "GraphJSON", "classical"))
	nodes := g["nodes"].([]any)
	if len(nodes) != 81 {
		t.Fatalf("%d nodes, want 81", len(nodes))
	}
	kinds := map[string][]string{}
	for _, x := range nodes {
		n := x.(map[string]any)
		kinds[n["kind"].(string)] = append(kinds[n["kind"].(string)], n["id"].(string))
	}
	if got := kinds["coast"]; !reflect.DeepEqual(got, []string{"bul/ec", "bul/sc", "spa/nc", "spa/sc", "stp/nc", "stp/sc"}) {
		t.Fatalf("coasts %v", got)
	}
	seas := []string{"adr", "aeg", "bal", "bar", "bla", "bot", "eas", "eng", "gol", "hel", "ion", "iri", "mid", "nat", "nrg", "nth", "ska", "tys", "wes"}
	if got := kinds["sea"]; !reflect.DeepEqual(got, seas) {
		t.Fatalf("seas %v", got)
	}
	// stp, spa and bul reach the sea only through their coast nodes; they still count as coastal.
	if got := kinds["land"]; !reflect.DeepEqual(got, []string{"boh", "bud", "bur", "gal", "mos", "mun", "par", "ruh", "ser", "sil", "tyr", "ukr", "vie", "war"}) {
		t.Fatalf("land %v", got)
	}
	if len(kinds["coastal"]) != 42 {
		t.Fatalf("land %d coastal %d", len(kinds["land"]), len(kinds["coastal"]))
	}
	if n := len(g["scs"].([]any)); n != 34 {
		t.Fatalf("%d SCs", n)
	}
	homes := g["homeSCs"].(map[string]any)
	total := 0
	for n, ps := range homes {
		want := 3
		if n == "Russia" {
			want = 4
		}
		if len(ps.([]any)) != want {
			t.Fatalf("home SCs of %s: %v", n, ps)
		}
		total += want
	}
	if total != 22 || len(homes) != 7 {
		t.Fatalf("home SC total %d over %d nations", total, len(homes))
	}
	if got := unitMap(t, g["startUnits"]); !reflect.DeepEqual(got, classicalStartUnits) {
		t.Fatalf("start units %v", got)
	}
	edges := map[string][]string{}
	for _, x := range g["edges"].([]any) {
		e := x.(map[string]any)
		edges[e["from"].(string)+"-"+e["to"].(string)] = strs(e["flags"])
	}
	has := func(a, b, flag string) {
		for _, key := range []string{a + "-" + b, b + "-" + a} {
			fs, ok := edges[key]
			if !ok {
				t.Fatalf("edge %s missing", key)
			}
			found := false
			for _, f := range fs {
				found = found || f == flag
			}
			if !found {
				t.Fatalf("edge %s flags %v lack %s", key, fs, flag)
			}
		}
	}
	has("den", "kie", "Land")
	has("mos", "stp", "Land")
	has("lon", "nth", "Sea")
	has("stp/nc", "bar", "Sea")
	has("spa/sc", "gol", "Sea")
	if _, ok := edges["par-lon"]; ok {
		t.Fatal("edge par-lon exists")
	}
	if _, ok := edges["lon-par"]; ok {
		t.Fatal("edge lon-par exists")
	}
}

func TestGraphJSONPure(t *testing.T) {
	g := obj(t, mustCall(t, "GraphJSON", "pure"))
	if len(g["nodes"].([]any)) != 7 || len(g["edges"].([]any)) != 42 || len(g["scs"].([]any)) != 7 {
		t.Fatalf("pure graph %d nodes %d edges", len(g["nodes"].([]any)), len(g["edges"].([]any)))
	}
}
