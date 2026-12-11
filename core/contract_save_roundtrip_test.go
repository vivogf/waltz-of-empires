package core_test

import (
	"fmt"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
)

// Every save the engine itself writes must pass Load's content checks and round-trip byte
// for byte: the checks may only refuse hand-edited or broken files.

// roundTripEveryStop plays a game and checks Save(Load(S)) == S at every stop until the
// year passes until or the game ends. It returns the stops seen per kind.
func roundTripEveryStop(t *testing.T, cfg string, until int, seen map[string]int) {
	t.Helper()
	playRoundTrips(t, cfg, until, seen, false)
}

// firstDifference shows both strings around their first differing byte.
func firstDifference(a, b string) string {
	i := 0
	for i < len(a) && i < len(b) && a[i] == b[i] {
		i++
	}
	from := max(0, i-300)
	return fmt.Sprintf("uninterrupted …%s…\nreloaded      …%s…", a[from:min(len(a), i+200)], b[from:min(len(b), i+200)])
}

// roundTripAndContinue is roundTripEveryStop for bot-only games that also advances the loaded
// copy at every stop and checks that its Save equals the uninterrupted game's Save after the
// same Advance.
func roundTripAndContinue(t *testing.T, cfg string, until int, seen map[string]int) {
	t.Helper()
	playRoundTrips(t, cfg, until, seen, true)
}

func playRoundTrips(t *testing.T, cfg string, until int, seen map[string]int, continuation bool) {
	t.Helper()
	human := humanOf(t, cfg)
	id, st := newGame(t, cfg)
	for i := 0; i < 400; i++ {
		s := mustCall(t, "Save", id)
		loaded, _ := loadSave(t, s)
		if again := mustCall(t, "Save", loaded); again != s {
			t.Fatalf("%s at %s: Save(Load(S)) differs from S", cfg, phaseStr(st["phase"]))
		}
		if continuation && human == "" && !st["finished"].(bool) {
			_, _, typ := phaseOf(st["phase"])
			seen[typ]++
			if len(list(st["dislodged"])) > 0 {
				seen["dislodged"]++
			}
			if y, _, _ := phaseOf(st["phase"]); y > until {
				mustCall(t, "DeleteGame", loaded)
				return
			}
			before := phaseStr(st["phase"])
			mustCall(t, "Advance", loaded)
			st = callObj(t, "Advance", id)["state"].(map[string]any)
			if a, b := mustCall(t, "Save", id), mustCall(t, "Save", loaded); a != b {
				t.Fatalf("%s at %s: Advance after Load differs from the uninterrupted game:\n%s", cfg, before, firstDifference(a, b))
			}
			mustCall(t, "DeleteGame", loaded)
			continue
		}
		mustCall(t, "DeleteGame", loaded)
		_, _, typ := phaseOf(st["phase"])
		seen[typ]++
		if len(list(st["dislodged"])) > 0 {
			seen["dislodged"]++
		}
		if st["finished"].(bool) {
			seen["finished"]++
			if st["winner"] != "" {
				seen["winner"]++
			}
			return
		}
		if y, _, _ := phaseOf(st["phase"]); y > until {
			return
		}
		if human != "" {
			submit(t, id, human, humanPolicy(t, id, human))
			seen["pending"]++
			s := mustCall(t, "Save", id)
			loaded, _ := loadSave(t, s)
			if again := mustCall(t, "Save", loaded); again != s {
				t.Fatalf("%s at %s with pending orders: Save(Load(S)) differs from S", cfg, phaseStr(st["phase"]))
			}
			mustCall(t, "DeleteGame", loaded)
		}
		st = callObj(t, "Advance", id)["state"].(map[string]any)
	}
	t.Fatalf("%s: no end", cfg)
}

func TestEveryEngineSaveRoundTrips(t *testing.T) {
	seen := map[string]int{}
	for seed := 1; seed <= 10; seed++ {
		roundTripEveryStop(t, fmt.Sprintf(`{"variant":"classical","seed":%d,"human":"","botLevel":"random"}`, seed), 1906, seen)
	}
	for seed := 1; seed <= 4; seed++ {
		roundTripEveryStop(t, fmt.Sprintf(`{"variant":"classical","seed":%d,"human":"England","botLevel":"random"}`, seed), 1906, seen)
	}
	for seed := 1; seed <= 6; seed++ {
		roundTripEveryStop(t, fmt.Sprintf(`{"variant":"pure","seed":%d,"human":"","botLevel":"random"}`, seed), 1931, seen)
	}
	for _, k := range []string{"Movement", "Retreat", "Adjustment", "dislodged", "pending", "finished"} {
		if seen[k] == 0 {
			t.Fatalf("no stop with %s: %v", k, seen)
		}
	}
	t.Logf("stops checked: %v", seen)
	// The S6 maps: one bot-only game each to its end, saved, loaded and continued at every stop.
	for _, v := range newIDs {
		perMap := map[string]int{}
		roundTripAndContinue(t, fmt.Sprintf(`{"variant":%q,"seed":1,"human":"","botLevel":"normal"}`, v), 1<<30, perMap)
		if perMap["finished"] == 0 || perMap["Movement"] == 0 || perMap["Adjustment"] == 0 {
			t.Fatalf("%s: stops %v", v, perMap)
		}
		t.Logf("%s stops checked: %v", v, perMap)
	}
}

// A game that ended in a draw at the year cap is saved in the first phase after lastYear.
func TestDrawAtYearCapRoundTrips(t *testing.T) {
	id, _ := newGame(t, gameCfg(1, ""))
	save := callObj(t, "Save", id)
	save["phase"] = phaseObj(1931, "Fall", "Movement")
	id, st := loadSave(t, toJSON(t, save))
	for i := 0; i < 5 && !st["finished"].(bool); i++ {
		st = callObj(t, "Advance", id)["state"].(map[string]any)
	}
	if !st["draw"].(bool) {
		t.Fatalf("no draw at %s", phaseStr(st["phase"]))
	}
	s := mustCall(t, "Save", id)
	loaded, _ := loadSave(t, s)
	if again := mustCall(t, "Save", loaded); again != s {
		t.Fatal("Save(Load(S)) differs from S")
	}
	if y, _, _ := phaseOf(st["phase"]); y != 1932 {
		t.Fatalf("draw saved at %s", phaseStr(st["phase"]))
	}
}

// Hundred advances 5 years per turn, so its draw stops at the year cap + 5 (1735 Movement
// after the last year 1730); that save must load too.
func TestDrawAtYearCapRoundTripsHundred(t *testing.T) {
	id, _ := newGame(t, `{"variant":"hundred","seed":1,"human":"","botLevel":"random"}`)
	save := callObj(t, "Save", id)
	save["phase"] = phaseObj(1730, "Year", "Movement")
	id, st := loadSave(t, toJSON(t, save))
	for i := 0; i < 5 && !st["finished"].(bool); i++ {
		st = callObj(t, "Advance", id)["state"].(map[string]any)
	}
	if !st["draw"].(bool) {
		t.Fatalf("no draw at %s", phaseStr(st["phase"]))
	}
	s := mustCall(t, "Save", id)
	loaded, _ := loadSave(t, s)
	if again := mustCall(t, "Save", loaded); again != s {
		t.Fatal("Save(Load(S)) differs from S")
	}
	if y, _, _ := phaseOf(st["phase"]); y != 1735 {
		t.Fatalf("draw saved at %s", phaseStr(st["phase"]))
	}
}

// staleDislodgerScenario plays one Spring 1901 Movement in which the German fleet in hel is
// dislodged with no retreat (godip removes it but keeps dislodgers[nth]=hel until the Retreat
// phase ends) and a second unit is dislodged with a retreat, so the game stops in Retreat.
func staleDislodgerScenario(t *testing.T, human string, units map[string]any, orders map[string][][]string) string {
	t.Helper()
	id, _ := newGame(t, gameCfg(1, human))
	s := callObj(t, "Save", id)
	s["units"] = units
	id, _ = loadSave(t, toJSON(t, s))
	for _, n := range keys(func() map[string]any {
		m := map[string]any{}
		for n := range orders {
			m[n] = true
		}
		return m
	}()) {
		if r := submit(t, id, n, orders[n]); int(r["accepted"].(float64)) != len(orders[n]) {
			t.Fatalf("%s orders refused: %v", n, r["results"])
		}
	}
	st := callObj(t, "Advance", id)["state"].(map[string]any)
	if _, _, typ := phaseOf(st["phase"]); typ != "Retreat" || len(list(st["dislodged"])) != 1 {
		t.Fatalf("stopped at %s with dislodged %v", phaseStr(st["phase"]), st["dislodged"])
	}
	save := callObj(t, "Save", id)
	if save["dislodgers"].(map[string]any)["nth"] != "hel" {
		t.Fatalf("no stale dislodgers entry: %v", save["dislodgers"])
	}
	if _, ok := save["dislodgeds"].(map[string]any)["hel"]; ok {
		t.Fatal("hel still dislodged")
	}
	return id
}

// Regression: a Retreat save with a dislodgers entry whose victim had no retreat (and was
// removed) loads, round-trips byte for byte and continues like the original game.
func TestStaleDislodgerSaveLoads(t *testing.T) {
	hel := func(extra map[string]any) map[string]any {
		u := map[string]any{"hel": unit("Germany", "Fleet"), "nth": unit("England", "Fleet"), "den": unit("England", "Fleet"),
			"kie": unit("England", "Army"), "hol": unit("England", "Army")}
		for k, v := range extra {
			u[k] = v
		}
		return u
	}
	helOrders := [][]string{{"nth", "Move", "hel"}, {"den", "Support", "nth", "hel"}, {"kie", "Hold"}, {"hol", "Hold"}}
	cases := []struct {
		name    string
		retreat string // nation of the unit that can retreat
		units   map[string]any
		orders  map[string][][]string
	}{
		{"land", "Italy",
			hel(map[string]any{"tyr": unit("Italy", "Army"), "ven": unit("Austria", "Army"), "pie": unit("Austria", "Army")}),
			map[string][][]string{"England": helOrders, "Germany": {{"hel", "Hold"}}, "Italy": {{"tyr", "Hold"}},
				"Austria": {{"ven", "Move", "tyr"}, {"pie", "Support", "ven", "tyr"}}}},
		{"convoy", "France",
			hel(map[string]any{"bre": unit("France", "Army"), "wal": unit("Turkey", "Army"), "eng": unit("Turkey", "Fleet"), "gas": unit("Turkey", "Army")}),
			map[string][][]string{"England": helOrders, "Germany": {{"hel", "Hold"}}, "France": {{"bre", "Hold"}},
				"Turkey": {{"wal", "Move", "bre"}, {"eng", "Convoy", "wal", "bre"}, {"gas", "Support", "wal", "bre"}}}},
	}
	for _, c := range cases {
		for _, human := range []string{"", c.retreat} {
			t.Run(c.name+"/human="+human, func(t *testing.T) {
				orders := map[string][][]string{}
				for n, o := range c.orders {
					orders[n] = o
				}
				id := staleDislodgerScenario(t, human, c.units, orders)
				s := mustCall(t, "Save", id)
				loaded, st := loadSave(t, s)
				if again := mustCall(t, "Save", loaded); again != s {
					t.Fatal("Save(Load(S)) differs from S")
				}
				delete(st, "gameId")
				if want := withoutKeys(t, mustCall(t, "State", id), "gameId"); !reflect.DeepEqual(st, want) {
					t.Fatal("loaded State differs")
				}
				lockstep(t, id, loaded, 1902, nil)
			})
		}
	}
}

// A game won by a solo is saved with its winner and round-trips.
func TestSoloWinnerRoundTrips(t *testing.T) {
	id, _ := crafted(t, func(s map[string]any) {
		s["phase"] = phaseObj(1901, "Fall", "Movement")
		s["units"] = map[string]any{"ukr": unit("England", "Army"), "lon": unit("England", "Fleet"), "por": unit("France", "Army")}
		scs := map[string]any{}
		n := 0
		for _, p := range sortedSCs() {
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
	if st["winner"] != "England" || !st["finished"].(bool) {
		t.Fatalf("winner %v finished %v", st["winner"], st["finished"])
	}
	s := mustCall(t, "Save", id)
	loaded, _ := loadSave(t, s)
	if again := mustCall(t, "Save", loaded); again != s {
		t.Fatal("Save(Load(S)) differs from S")
	}
}

func sortedSCs() []string {
	m := map[string]any{}
	for p := range classicalSCs {
		m[p] = true
	}
	return keys(m)
}

// The saves exported for the Kotlin fake engine load and round-trip too.
func TestExportedFixtureSavesRoundTrip(t *testing.T) {
	paths, err := filepath.Glob(filepath.Join("testdata", "fixtures", "save_*.json"))
	if err != nil || len(paths) == 0 {
		t.Fatalf("no exported saves: %v", err)
	}
	for _, p := range paths {
		raw, err := os.ReadFile(p)
		if err != nil {
			t.Fatal(err)
		}
		s := strings.TrimRight(string(raw), "\n")
		loaded, _ := loadSave(t, s)
		if again := mustCall(t, "Save", loaded); again != s {
			t.Fatalf("%s: Save(Load(S)) differs from S", p)
		}
	}
}
