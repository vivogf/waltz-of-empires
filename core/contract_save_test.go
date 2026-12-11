package core_test

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"reflect"
	"sort"
	"strings"
	"sync"
	"testing"

	"greatpowers/core"
)

// Save/Load, determinism and API-wide checks, driven through JSON strings only.

// withoutKeys decodes a JSON object and drops the named top-level keys.
func withoutKeys(t *testing.T, s string, drop ...string) map[string]any {
	t.Helper()
	m := obj(t, s)
	for _, k := range drop {
		delete(m, k)
	}
	return m
}

// phasesWithoutTimes drops botThinkMs, the only timing value, from Advance phases.
func phasesWithoutTimes(phases []any) []any {
	res := make([]any, len(phases))
	for i, p := range phases {
		cp := map[string]any{}
		for k, v := range p.(map[string]any) {
			if k != "botThinkMs" {
				cp[k] = v
			}
		}
		res[i] = cp
	}
	return res
}

func sha(s string) string {
	h := sha256.Sum256([]byte(s))
	return hex.EncodeToString(h[:])
}

// playSave runs Loop L on a new game and returns its Save.
func playSave(t *testing.T, cfg string) string {
	t.Helper()
	id, st := newGame(t, cfg)
	loopL(t, id, st, nil)
	return mustCall(t, "Save", id)
}

func loadSave(t *testing.T, save string) (string, map[string]any) {
	t.Helper()
	res := callObj(t, "Load", save)
	return res["gameId"].(string), res["state"].(map[string]any)
}

// VAL-CORE-011 (h): the default bot level is saved for every bot nation.
func TestNewGameDefaultBotLevelInSave(t *testing.T) {
	id, _ := newGame(t, `{"variant":"classical","seed":1,"human":"England"}`)
	levels := callObj(t, "Save", id)["botLevels"].(map[string]any)
	want := map[string]any{}
	for _, n := range classicalNations {
		if n != "England" {
			want[n] = "normal"
		}
	}
	if !reflect.DeepEqual(levels, want) {
		t.Fatalf("botLevels %v, want %v", levels, want)
	}
}

// VAL-CORE-012: the 10 error cases of unknown variants, games and nations.
func TestUnknownVariantGameNationErrors(t *testing.T) {
	live, _ := newGame(t, gameCfg(1, "England"))
	deleted, _ := newGame(t, gameCfg(2, "England"))
	if out := mustCall(t, "DeleteGame", deleted); out != "{}" {
		t.Fatalf("DeleteGame = %s", out)
	}
	cases := []struct {
		call   string
		args   []string
		prefix string
	}{
		{"NewGame", []string{`{"variant":"nope","seed":1}`}, "unknown_variant: "},
		{"GraphJSON", []string{"nope"}, "unknown_variant: "},
		{"State", []string{"no-such-game"}, "unknown_game: "},
		{"LegalOrders", []string{"no-such-game", "England"}, "unknown_game: "},
		{"Submit", []string{"no-such-game", "England", `{"orders":[]}`}, "unknown_game: "},
		{"Advance", []string{"no-such-game"}, "unknown_game: "},
		{"Save", []string{"no-such-game"}, "unknown_game: "},
		{"DeleteGame", []string{"no-such-game"}, "unknown_game: "},
		{"State", []string{deleted}, "unknown_game: "},
		{"LegalOrders", []string{live, "Narnia"}, "unknown_nation: "},
		{"Submit", []string{live, "Narnia", `{"orders":[]}`}, "unknown_nation: "},
	}
	for _, c := range cases {
		out, err := calls[c.call](c.args...)
		if err == nil || out != "" || !errorShape.MatchString(err.Error()) || !strings.HasPrefix(err.Error(), c.prefix) {
			t.Fatalf("%s%q: out=%q err=%v, want prefix %q", c.call, c.args, out, err, c.prefix)
		}
	}
	mustCall(t, "State", live)
}

// VAL-CORE-013: malformed inputs return errors (or all-rejected Submit results), never a
// recovered panic.
func TestMalformedInputsNeverCrash(t *testing.T) {
	for _, in := range []string{"", "{", "null", `{"variant":"classical","seed":"x"}`, `{"variant":"classical","seed":1,"human":"Narnia"}`} {
		if _, err := core.NewGame(in); err == nil || strings.HasPrefix(err.Error(), "internal:") {
			t.Fatalf("NewGame(%q): %v", in, err)
		}
	}
	id, _ := newGame(t, gameCfg(1, "England"))
	for _, in := range []string{"", "{", `{"orders":[[]]}`, `{"orders":[["lon"]]}`, `{"orders":[[1,2]]}`} {
		out, err := core.Submit(id, "England", in)
		if err != nil {
			if strings.HasPrefix(err.Error(), "internal:") {
				t.Fatalf("Submit(%q): %v", in, err)
			}
			continue
		}
		for _, r := range list(obj(t, out)["results"]) {
			if r.(map[string]any)["ok"] != false {
				t.Fatalf("Submit(%q) accepted %v", in, r)
			}
		}
	}
	save := mustCall(t, "Save", id)
	noVersion := obj(t, save)
	delete(noVersion, "version")
	for _, in := range []string{"", "{}", `{"version":1}`, `{"version":1,"variant":"nope"}`, `{"version":"1"}`, `{"version":1.5}`,
		`{"version":null}`, save[:len(save)/2], toJSON(t, noVersion)} {
		if _, err := core.Load(in); err == nil || !errorShape.MatchString(err.Error()) || strings.HasPrefix(err.Error(), "internal:") {
			t.Fatalf("Load(%.60q): %v", in, err)
		}
	}
	mustCall(t, "Version")
}

// VAL-CORE-015: repeated calls are byte-identical and lists are sorted.
func TestOutputCanonicalAndSorted(t *testing.T) {
	id, _ := newGame(t, gameCfg(1, ""))
	check := func() {
		for _, c := range [][]string{{"State", id}, {"LegalOrders", id, "Russia"}, {"Save", id}, {"Variants"}, {"GraphJSON", "classical"}} {
			a := mustCall(t, c[0], c[1:]...)
			if b := mustCall(t, c[0], c[1:]...); a != b {
				t.Fatalf("%v: two calls differ", c)
			}
			isCanonical(t, a)
		}
		st := callObj(t, "State", id)
		for _, k := range []string{"units", "dislodged"} {
			var ps []string
			for _, u := range list(st[k]) {
				ps = append(ps, u.(map[string]any)["province"].(string))
			}
			if !sort.StringsAreSorted(ps) {
				t.Fatalf("%s not sorted: %v", k, ps)
			}
		}
		for n, l := range st["pendingOrders"].(map[string]any) {
			var srcs []string
			for _, o := range list(l) {
				srcs = append(srcs, tokens(o)[0])
			}
			if !sort.StringsAreSorted(srcs) {
				t.Fatalf("pendingOrders[%s] not sorted: %v", n, srcs)
			}
		}
	}
	submit(t, id, "Russia", [][]string{{"war", "Hold"}, {"stp/sc", "Move", "bot"}, {"mos", "Hold"}})
	check()
	for i := 0; i < 3; i++ {
		mustCall(t, "Advance", id)
	}
	check()
}

// VAL-CORE-030 (a), (c): same seed ⇒ byte-identical Save; another seed differs. The
// cross-process half (b) is TestExportFixtures comparing save_classical_seed42_1905.json.
func TestSameSeedByteIdenticalSave(t *testing.T) {
	cfg := `{"variant":"classical","seed":%d,"human":"","botLevel":"random"}`
	a := playSave(t, fmt.Sprintf(cfg, 42))
	b := playSave(t, fmt.Sprintf(cfg, 42))
	if a != b {
		t.Fatalf("seed 42 saves differ: %s vs %s", sha(a), sha(b))
	}
	if y, _, _ := phaseOf(obj(t, a)["phase"]); y < 1905 {
		t.Fatalf("game stopped at %d", y)
	}
	if c := playSave(t, fmt.Sprintf(cfg, 43)); c == a {
		t.Fatal("seed 43 save equals seed 42 save")
	}
}

// lockstep advances a and b together until year > until or the game ends, checking that
// states and phases agree except for gameId and botThinkMs. before runs before each step.
func lockstep(t *testing.T, a, b string, until int, before func()) int {
	t.Helper()
	n := 0
	for ; n < 200; n++ {
		st := callObj(t, "State", a)
		if y, _, _ := phaseOf(st["phase"]); st["finished"].(bool) || y > until {
			break
		}
		if before != nil {
			before()
		}
		ra, rb := callObj(t, "Advance", a), callObj(t, "Advance", b)
		sa, sb := ra["state"].(map[string]any), rb["state"].(map[string]any)
		delete(sa, "gameId")
		delete(sb, "gameId")
		if !reflect.DeepEqual(sa, sb) {
			t.Fatalf("step %d: states differ\n%s\n%s", n, toJSON(t, sa), toJSON(t, sb))
		}
		if !reflect.DeepEqual(phasesWithoutTimes(list(ra["phases"])), phasesWithoutTimes(list(rb["phases"]))) {
			t.Fatalf("step %d: phases differ", n)
		}
	}
	if sa, sb := mustCall(t, "Save", a), mustCall(t, "Save", b); sa != sb {
		t.Fatalf("final saves differ after %d steps", n)
	}
	return n
}

// advanceTo calls Advance until the phase is at or after (year, season) Movement.
func advanceTo(t *testing.T, id string, year int, season string) {
	t.Helper()
	order := map[string]int{"Spring": 0, "Fall": 1}
	for i := 0; i < 200; i++ {
		y, s, typ := phaseOf(callObj(t, "State", id)["phase"])
		if y > year || (y == year && order[s] >= order[season] && (typ == "Movement" || order[s] > order[season])) {
			return
		}
		mustCall(t, "Advance", id)
	}
	t.Fatal("did not reach the phase")
}

// VAL-CORE-031 (a)–(c): Save → Load → continue equals uninterrupted play.
func TestSaveLoadContinueEqualsUninterrupted(t *testing.T) {
	a, _ := newGame(t, gameCfg(7, ""))
	advanceTo(t, a, 1902, "Fall")
	b, st := loadSave(t, mustCall(t, "Save", a))
	delete(st, "gameId")
	if want := withoutKeys(t, mustCall(t, "State", a), "gameId"); !reflect.DeepEqual(st, want) {
		t.Fatalf("loaded state differs:\n%s\n%s", toJSON(t, st), toJSON(t, want))
	}
	if n := lockstep(t, a, b, 1905, nil); n < 10 {
		t.Fatalf("only %d lockstep steps", n)
	}
}

// VAL-CORE-031 (d): Save(Load(S)) == S at Movement, Retreat (with dislodged units) and
// Adjustment stops.
func TestSaveLoadRoundTripAtStops(t *testing.T) {
	found := map[string]int{}
	for seed := 1; seed <= 10; seed++ {
		if seed > 3 && found["Retreat"] >= 3 {
			break
		}
		id, st := newGame(t, gameCfg(seed, ""))
		seen := map[string]bool{}
		loopL(t, id, st, func(st map[string]any) {
			_, _, typ := phaseOf(st["phase"])
			if seen[typ] || (typ == "Retreat" && len(list(st["dislodged"])) == 0) {
				return
			}
			seen[typ] = true
			found[typ]++
			s := mustCall(t, "Save", id)
			loaded, _ := loadSave(t, s)
			if again := mustCall(t, "Save", loaded); again != s {
				t.Fatalf("seed %d %s: Save(Load(S)) differs from S", seed, phaseStr(st["phase"]))
			}
		})
	}
	if found["Movement"] < 3 || found["Retreat"] < 3 || found["Adjustment"] < 3 {
		t.Fatalf("round trips per phase type: %v", found)
	}
}

// firstPaths is one order per root of the tree: the first path in sorted order.
func firstPaths(tree map[string]any) [][]string {
	res := [][]string{}
	seen := map[string]bool{}
	for _, p := range treePaths(tree) {
		if !seen[p[0]] {
			seen[p[0]] = true
			res = append(res, p)
		}
	}
	return res
}

// VAL-CORE-031 (e): the same with a human England who submits the same orders in both games.
func TestSaveLoadLockstepWithHuman(t *testing.T) {
	a, _ := newGame(t, gameCfg(7, "England"))
	play := func(ids ...string) {
		orders := firstPaths(legalTree(t, ids[0], "England"))
		for _, id := range ids {
			submit(t, id, "England", orders)
		}
	}
	for i := 0; i < 200; i++ {
		y, s, _ := phaseOf(callObj(t, "State", a)["phase"])
		if y > 1902 || (y == 1902 && s == "Fall") {
			break
		}
		play(a)
		mustCall(t, "Advance", a)
	}
	b, _ := loadSave(t, mustCall(t, "Save", a))
	lockstep(t, a, b, 1904, func() { play(a, b) })
	if y, s, _ := phaseOf(callObj(t, "State", a)["phase"]); y != 1905 || s != "Spring" {
		t.Fatalf("ended at %s %d", s, y)
	}
}

// VAL-CORE-032: a nation's bot orders do not depend on whether another nation is a bot.
func TestBotSeedPerDecision(t *testing.T) {
	x, _ := newGame(t, gameCfg(5, ""))
	y, _ := newGame(t, gameCfg(5, "England"))
	ordersOf := func(id string) map[string][]string {
		rep := list(callObj(t, "Advance", id)["phases"])[0].(map[string]any)
		if _, s, typ := phaseOf(rep["phase"]); s != "Spring" || typ != "Movement" {
			t.Fatalf("first report %s", phaseStr(rep["phase"]))
		}
		res := map[string][]string{}
		for _, o := range list(rep["orders"]) {
			m := o.(map[string]any)
			if m["nation"] != "England" {
				res[m["nation"].(string)] = append(res[m["nation"].(string)], strings.Join(tokens(m["order"]), " "))
			}
		}
		return res
	}
	ox, oy := ordersOf(x), ordersOf(y)
	if len(ox) != 6 || !reflect.DeepEqual(ox, oy) {
		t.Fatalf("bot orders differ:\n%v\n%v", ox, oy)
	}
}

// VAL-CORE-033: save format version 1, its keys, and future versions refused.
func TestSaveVersionAndFutureVersion(t *testing.T) {
	id, _ := newGame(t, gameCfg(1, "England"))
	s := callObj(t, "Save", id)
	if s["version"] != 1.0 || callObj(t, "Version")["saveFormat"] != 1.0 {
		t.Fatalf("version %v", s["version"])
	}
	for _, k := range []string{"variant", "seed", "human", "botLevels", "phase", "units", "supplyCenters", "dislodgeds",
		"dislodgers", "bounces", "control", "pendingOrders", "history", "winner"} {
		if _, ok := s[k]; !ok {
			t.Fatalf("save lacks %s", k)
		}
	}
	if _, ok := s["createdAt"]; ok {
		t.Fatal("save has createdAt")
	}
	for _, v := range []int{2, 999} {
		s["version"] = v
		_, err := core.Load(toJSON(t, s))
		if want := fmt.Sprintf("save: unsupported version %d", v); err == nil || err.Error() != want {
			t.Fatalf("Load version %d: %v, want %q", v, err, want)
		}
	}
}

// VAL-CORE-034: null maps load as empty maps and the game continues.
func TestLoadNullMaps(t *testing.T) {
	id, _ := newGame(t, gameCfg(3, ""))
	advanceTo(t, id, 1902, "Spring")
	s := callObj(t, "Save", id)
	fields := []string{"dislodgeds", "dislodgers", "bounces", "pendingOrders"}
	for _, k := range fields {
		s[k] = nil
	}
	loaded, _ := loadSave(t, toJSON(t, s))
	for i := 0; i < 5; i++ {
		mustCall(t, "Advance", loaded)
	}
	raw := mustCall(t, "Save", loaded)
	for _, k := range fields {
		if !strings.Contains(raw, `"`+k+`":{`) {
			t.Fatalf("%s is not an object in %s", k, raw)
		}
	}
}

// VAL-CORE-014: 8 games played at once from 8 goroutines. Run with -race to check for data
// races; without it the test still checks for errors.
func TestConcurrentGames(t *testing.T) {
	var wg sync.WaitGroup
	errs := make(chan error, 8)
	for seed := 1; seed <= 8; seed++ {
		wg.Add(1)
		go func(seed int) {
			defer wg.Done()
			errs <- playConcurrently(seed)
		}(seed)
	}
	wg.Wait()
	close(errs)
	for err := range errs {
		if err != nil {
			t.Error(err)
		}
	}
}

func playConcurrently(seed int) error {
	out, err := core.NewGame(gameCfg(seed, ""))
	if err != nil {
		return err
	}
	var res struct {
		GameID string `json:"gameId"`
	}
	if err := json.Unmarshal([]byte(out), &res); err != nil {
		return err
	}
	id := res.GameID
	for i := 0; i < 200; i++ {
		raw, err := core.State(id)
		if err != nil {
			return err
		}
		var st struct {
			Phase    struct{ Year int } `json:"phase"`
			Finished bool               `json:"finished"`
		}
		if err := json.Unmarshal([]byte(raw), &st); err != nil {
			return err
		}
		if st.Finished || st.Phase.Year > 1905 {
			return nil
		}
		if _, err := core.LegalOrders(id, "Russia"); err != nil {
			return err
		}
		if _, err := core.Save(id); err != nil {
			return err
		}
		if _, err := core.Advance(id); err != nil {
			return fmt.Errorf("seed %d: %w", seed, err)
		}
	}
	return fmt.Errorf("seed %d: 200 calls without end", seed)
}
