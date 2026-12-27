package core_test

import (
	"fmt"
	"os"
	"path/filepath"
	"reflect"
	"sort"
	"strconv"
	"strings"
	"testing"
)

// Contract tests of the S6 variant registry (VAL-VAR-013 … 020). JSON in, JSON out.

// shippedIDs are the registered IDs (15) in menu order.
var shippedIDs = []string{"classical", "classical-fva", "classical-gvi", "coldwar", "ancientmediterranean", "civilwar",
	"wwii", "southamerica4", "northseawars", "treatyofverdun", "hundred", "atlanticcolonies", "veyrnel", "sengoku8", "pure"}

// newIDs lists every registered variant except classical and pure.
var newIDs = shippedIDs[1 : len(shippedIDs)-1]

var convertedIDs = []string{"civilwar", "wwii", "southamerica4", "treatyofverdun", "atlanticcolonies"}

func isConverted(id string) bool {
	for _, c := range convertedIDs {
		if c == id {
			return true
		}
	}
	return false
}

// variantsByID returns the Variants() entries by id and the ids in output order.
func variantsByID(t *testing.T) (map[string]map[string]any, []string) {
	t.Helper()
	byID := map[string]map[string]any{}
	var ids []string
	for _, x := range list(callObj(t, "Variants")["variants"]) {
		e := x.(map[string]any)
		id := e["id"].(string)
		if byID[id] != nil {
			t.Fatalf("duplicate id %s", id)
		}
		byID[id] = e
		ids = append(ids, id)
	}
	return byID, ids
}

// VAL-VAR-013: exactly the registered IDs, once each, in menu order; only pure is out of the picker.
func TestVariantsListsShippedIDs(t *testing.T) {
	byID, ids := variantsByID(t)
	if !reflect.DeepEqual(ids, shippedIDs) {
		t.Fatalf("ids %v, want %v", ids, shippedIDs)
	}
	for _, id := range ids {
		if want := id != "pure"; byID[id]["inPicker"] != want {
			t.Errorf("%s: inPicker %v, want %v", id, byID[id]["inPicker"], want)
		}
	}
}

// Expected numbers table of the validation contract (Maps 2–10).
var expectedNumbers = []struct {
	id                         string
	powers                     int
	provinces, totalSCs, solo  int
	nations                    []string
	startYear                  int
	startSeason, startPhaseTyp string
}{
	{"classical-fva", 2, 75, 34, 18, []string{"Austria", "France"}, 1901, "Spring", "Movement"},
	{"classical-gvi", 2, 75, 34, 18, []string{"Germany", "Italy"}, 1901, "Spring", "Movement"},
	{"coldwar", 2, 90, 27, 17, nil, 1960, "Spring", "Movement"},
	{"ancientmediterranean", 5, 79, 34, 18, nil, 1, "Spring", "Movement"},
	{"civilwar", 2, 161, 59, 34, nil, 1860, "Spring", "Adjustment"},
	{"wwii", 5, 166, 74, 45, nil, 1938, "Spring", "Movement"},
	{"southamerica4", 4, 48, 24, 13, nil, 2000, "Spring", "Movement"},
	{"northseawars", 4, 31, 15, 8, nil, 0, "Spring", "Movement"},
	{"treatyofverdun", 3, 32, 15, 8, nil, 843, "Spring", "Movement"},
	{"hundred", 3, 41, 17, 9, nil, 1425, "Year", "Movement"},
	{"atlanticcolonies", 4, 119, 49, 25, nil, 1675, "Spring", "Movement"},
	{"veyrnel", 6, 68, 30, 16, []string{"Avelmar", "Nelvaris", "Orsent", "Seymora", "Tavrenia", "Tulmara"}, 3018, "Spring", "Movement"},
	{"sengoku8", 8, 81, 37, 25, []string{"Asakura", "Chosokabe", "Hojo", "Mori", "Oda", "Shimazu", "Takeda", "Uesugi"}, 1570, "Spring", "Movement"},
	{"pure", 7, 7, 7, 4, nil, 1901, "Spring", "Movement"},
}

// VAL-VAR-014: nations, provinces (no coasts), SCs, solo and start phase per the table; lastYear
// after the start year.
func TestVariantsMatchExpectedNumbers(t *testing.T) {
	byID, _ := variantsByID(t)
	for _, w := range expectedNumbers {
		e := byID[w.id]
		if e == nil {
			t.Errorf("%s missing", w.id)
			continue
		}
		ns := strs(e["nations"])
		if len(ns) != w.powers || (w.nations != nil && !reflect.DeepEqual(ns, w.nations)) {
			t.Errorf("%s: nations %v, want %d %v", w.id, ns, w.powers, w.nations)
		}
		for k, want := range map[string]int{"provinces": w.provinces, "totalSCs": w.totalSCs, "soloSCs": w.solo} {
			if e[k] != float64(want) {
				t.Errorf("%s: %s = %v, want %d", w.id, k, e[k], want)
			}
		}
		y, s, typ := phaseOf(e["startPhase"])
		if y != w.startYear || s != w.startSeason || typ != w.startPhaseTyp {
			t.Errorf("%s: startPhase %d %s %s", w.id, y, s, typ)
		}
		if ly, ok := e["lastYear"].(float64); !ok || ly != float64(int(ly)) || int(ly) <= y {
			t.Errorf("%s: lastYear %v not an integer after %d", w.id, e["lastYear"], y)
		}
	}
	// Every map lasts 31 rounds of builds like classical (1901–1931); hundred builds every 10 years.
	for id, want := range map[string]int{"civilwar": 1890, "hundred": 1730, "coldwar": 1990, "wwii": 1968, "veyrnel": 3048} {
		if byID[id]["lastYear"] != float64(want) {
			t.Errorf("%s: lastYear %v, want %d", id, byID[id]["lastYear"], want)
		}
	}
}

// VAL-VAR-014: hundred starts in 1425 with the season "Year", and one turn is 5 years.
func TestHundredTurnIsFiveYears(t *testing.T) {
	id, st := newGame(t, `{"variant":"hundred","seed":1,"human":"","botLevel":"normal"}`)
	if y, s, typ := phaseOf(st["phase"]); y != 1425 || s != "Year" || typ != "Movement" {
		t.Fatalf("start %d %s %s", y, s, typ)
	}
	years := []int{1425}
	for len(years) < 4 {
		st = callObj(t, "Advance", id)["state"].(map[string]any)
		y, s, _ := phaseOf(st["phase"])
		if s != "Year" {
			t.Fatalf("season %s", s)
		}
		if years[len(years)-1] != y {
			years = append(years, y)
		}
	}
	if !reflect.DeepEqual(years, []int{1425, 1430, 1435, 1440}) {
		t.Fatalf("years %v, want steps of 5 from 1425", years)
	}
}

// VAL-VAR-015: names, rules (en + ru), authors, attribution and start phase for every map; the
// attribution names the right source and licence.
func TestVariantsHaveRulesAndAuthors(t *testing.T) {
	byID, _ := variantsByID(t)
	for _, id := range shippedIDs {
		e := byID[id]
		for _, k := range []string{"name", "nameRu", "rules", "rulesRu", "createdBy", "adaptedBy", "attribution"} {
			if s, _ := e[k].(string); strings.TrimSpace(s) == "" {
				t.Errorf("%s: empty %s", id, k)
			}
		}
		if _, ok := e["startPhase"].(map[string]any); !ok {
			t.Errorf("%s: no startPhase", id)
		}
		attr := e["attribution"].(string)
		if isConverted(id) {
			if !strings.Contains(attr, "vDiplomacy") || !strings.Contains(attr, "AGPL-3.0") {
				t.Errorf("%s: attribution %q must name vDiplomacy and AGPL-3.0", id, attr)
			}
		} else if !strings.Contains(attr, "godip") || !strings.Contains(attr, "(GPL-3.0)") {
			t.Errorf("%s: attribution %q must name godip and GPL-3.0", id, attr)
		}
		// Both rule texts state the year cap.
		last := strconv.Itoa(int(e["lastYear"].(float64)))
		for _, k := range []string{"rules", "rulesRu"} {
			if !strings.Contains(e[k].(string), last) {
				t.Errorf("%s: %s does not state the last year %s", id, k, last)
			}
		}
	}
	// Special rules are explained (VAL-VAR-036 shows these texts).
	for id, want := range map[string][]string{
		"civilwar":       {"build phase", "exactly 3 units", "army or fleet"},
		"treatyofverdun": {"any supply centre you own"},
		"hundred":        {"any supply centre you own", "5 years"},
	} {
		for _, w := range want {
			if !strings.Contains(byID[id]["rules"].(string), w) {
				t.Errorf("%s: rules lack %q", id, w)
			}
		}
	}
	for id, want := range map[string]string{"civilwar": "ровно 3 юнита", "treatyofverdun": "в любом своём центре", "hundred": "в любом своём центре"} {
		if !strings.Contains(byID[id]["rulesRu"].(string), want) {
			t.Errorf("%s: rulesRu lacks %q", id, want)
		}
	}
}

// VAL-VAR-016: the classical modes reuse the classical map: modeOf, equal edges, only their two
// nations' start units, and no map assets of their own.
func TestClassicalModesReuseClassicalMap(t *testing.T) {
	byID, _ := variantsByID(t)
	classicalEdges := toJSON(t, callObj(t, "GraphJSON", "classical")["edges"])
	want := map[string]map[string]string{
		"classical-fva": {"bre": "France Fleet", "par": "France Army", "mar": "France Army", "tri": "Austria Fleet", "vie": "Austria Army", "bud": "Austria Army"},
		"classical-gvi": {"nap": "Italy Fleet", "rom": "Italy Army", "ven": "Italy Army", "kie": "Germany Fleet", "ber": "Germany Army", "mun": "Germany Army"},
	}
	for id, units := range want {
		if byID[id]["modeOf"] != "classical" {
			t.Errorf("%s: modeOf %v", id, byID[id]["modeOf"])
		}
		if got := toJSON(t, callObj(t, "GraphJSON", id)["edges"]); got != classicalEdges {
			t.Errorf("%s: edges differ from classical", id)
		}
		_, st := newGame(t, fmt.Sprintf(`{"variant":%q,"seed":1,"human":""}`, id))
		if got := unitMap(t, st["units"]); !reflect.DeepEqual(got, units) {
			t.Errorf("%s: start units %v, want %v", id, got, units)
		}
	}
	for _, id := range shippedIDs {
		if _, ok := byID[id]["modeOf"]; ok != strings.HasPrefix(id, "classical-") {
			t.Errorf("%s: modeOf present = %v", id, ok)
		}
	}
	maps := filepath.Join("..", "android", "shared", "src", "commonMain", "composeResources", "files", "maps")
	if _, err := os.Stat(filepath.Join(maps, "classical")); err != nil {
		t.Fatalf("classical map assets not found: %v", err)
	}
	for id := range want {
		if _, err := os.Stat(filepath.Join(maps, id)); err == nil {
			t.Errorf("%s has its own map assets", id)
		}
	}
}

// nodeIDByName returns the GraphJSON node id with the given long name.
func nodeIDByName(t *testing.T, variant string) map[string]string {
	t.Helper()
	res := map[string]string{}
	for _, x := range list(callObj(t, "GraphJSON", variant)["nodes"]) {
		n := x.(map[string]any)
		res[n["name"].(string)] = n["id"].(string)
	}
	return res
}

// VAL-VAR-017: Civil War starts in the Spring 1860 Adjustment phase without units; each power
// may build exactly 3 units, only at its 3 fixed SCs; after the builds the Spring 1860 moves
// follow with exactly those 6 units.
func TestCivilWarStartsWithThreeBuildsAtFixedSCs(t *testing.T) {
	ids := nodeIDByName(t, "civilwar")
	fixed := map[string][]string{
		"Confederacy": {ids["North Carolina"], ids["Tennessee"], ids["Georgia"]},
		"Union":       {ids["New Jersey"], ids["Ohio"], ids["New York City"]},
	}
	kinds := map[string]string{}
	for _, x := range list(callObj(t, "GraphJSON", "civilwar")["nodes"]) {
		n := x.(map[string]any)
		kinds[n["id"].(string)] = n["kind"].(string)
	}
	id, st := newGame(t, `{"variant":"civilwar","seed":1,"human":"Union","botLevel":"normal"}`)
	if y, s, typ := phaseOf(st["phase"]); y != 1860 || s != "Spring" || typ != "Adjustment" {
		t.Fatalf("start phase %d %s %s", y, s, typ)
	}
	if len(list(st["units"])) != 0 {
		t.Fatalf("units at the start: %v", st["units"])
	}
	adj := st["adjustments"].(map[string]any)
	if adj["Confederacy"] != 3.0 || adj["Union"] != 3.0 {
		t.Fatalf("adjustments %v", adj)
	}
	var builds []string
	for nation, scs := range fixed {
		lo := callObj(t, "LegalOrders", id, nation)
		if lo["maxOrders"] != 3.0 || lo["mustDisband"] != 0.0 {
			t.Fatalf("%s: maxOrders %v mustDisband %v", nation, lo["maxOrders"], lo["mustDisband"])
		}
		roots := map[string]bool{}
		var orders [][]string
		for _, p := range treePaths(lo["tree"].(map[string]any)) {
			if len(p) != 3 || p[1] != "Build" {
				t.Fatalf("%s: non-build path %v", nation, p)
			}
			b := base(p[0])
			roots[b] = true
			if p[2] == "Fleet" && kinds[b] != "coastal" {
				t.Errorf("%s: fleet offered at the inland SC %s", nation, b)
			}
			if p[2] == "Army" && p[0] != b {
				t.Errorf("%s: army offered on a coast %v", nation, p)
			}
		}
		want := map[string]bool{}
		for _, sc := range scs {
			want[sc] = true
			// Choose a fleet where one is offered, else an army.
			order := []string{sc, "Build", "Army"}
			for _, p := range treePaths(lo["tree"].(map[string]any)) {
				if base(p[0]) == sc && p[2] == "Fleet" {
					order = p
					break
				}
			}
			orders = append(orders, order)
			if kinds[sc] == "coastal" {
				hasFleet := false
				for _, p := range treePaths(lo["tree"].(map[string]any)) {
					hasFleet = hasFleet || (base(p[0]) == sc && p[2] == "Fleet")
				}
				if !hasFleet {
					t.Errorf("%s: no fleet offered at the coastal SC %s", nation, sc)
				}
			}
		}
		if !reflect.DeepEqual(roots, want) {
			t.Fatalf("%s: builds offered at %v, want exactly %v", nation, roots, want)
		}
		if res := submit(t, id, nation, orders); res["accepted"] != 3.0 {
			t.Fatalf("%s: submit %v", nation, res)
		}
		builds = append(builds, scs...)
	}
	adv := callObj(t, "Advance", id)
	st = adv["state"].(map[string]any)
	if y, s, typ := phaseOf(st["phase"]); y != 1860 || s != "Spring" || typ != "Movement" {
		t.Fatalf("after the builds: %d %s %s", y, s, typ)
	}
	var at []string
	for _, x := range list(st["units"]) {
		at = append(at, base(x.(map[string]any)["province"].(string)))
	}
	sort.Strings(at)
	sort.Strings(builds)
	if !reflect.DeepEqual(at, builds) {
		t.Fatalf("units at %v, want one at each of %v", at, builds)
	}
}

// VAL-VAR-020 (e): a bot-only Civil War game also opens with the build phase.
func TestCivilWarBotsBuildFirst(t *testing.T) {
	id, _ := newGame(t, `{"variant":"civilwar","seed":1,"human":""}`)
	adv := callObj(t, "Advance", id)
	ph := list(adv["phases"])[0].(map[string]any)
	if phaseStr(ph["phase"]) != "Spring 1860 Adjustment" || len(list(ph["built"])) != 6 {
		t.Fatalf("first phase %s built %v", phaseStr(ph["phase"]), ph["built"])
	}
}

// scenario loads a committed scenario save from testdata/scenarios.
func scenario(t *testing.T, name string) (string, map[string]any) {
	t.Helper()
	b, err := os.ReadFile(filepath.Join("testdata", "scenarios", name))
	if err != nil {
		t.Fatal(err)
	}
	return loadSave(t, string(b))
}

// VAL-VAR-018: on Treaty of Verdun and Hundred a nation may build on an owned SC outside its
// home SCs; on classical (control) it may not. Fixtures: testdata/scenarios/f-build-anywhere-*.json.
func TestBuildAnywhereOnVerdunAndHundred(t *testing.T) {
	for _, c := range []struct {
		file, nation, sc string
		home             string // an empty home SC, offered everywhere
		offered          bool
	}{
		{"f-build-anywhere-treatyofverdun.json", "West Francia", "", "", true},
		{"f-build-anywhere-hundred.json", "England", "", "", true},
		{"f-build-anywhere-classical.json", "England", "bel", "lon", false},
	} {
		t.Run(c.file, func(t *testing.T) {
			id, st := scenario(t, c.file)
			variant := st["variant"].(string)
			g := callObj(t, "GraphJSON", variant)
			homes := map[string]bool{}
			for _, p := range strs(g["homeSCs"].(map[string]any)[c.nation]) {
				homes[p] = true
			}
			occupied := map[string]bool{}
			for _, x := range list(st["units"]) {
				occupied[base(x.(map[string]any)["province"].(string))] = true
			}
			// The fixture is what it says: Adjustment, builds allowed, one owned empty non-home SC.
			if _, _, typ := phaseOf(st["phase"]); typ != "Adjustment" {
				t.Fatalf("phase %v", st["phase"])
			}
			if adj := st["adjustments"].(map[string]any)[c.nation].(float64); adj <= 0 {
				t.Fatalf("adjustments %v", adj)
			}
			sc := c.sc
			if sc == "" {
				for p, n := range st["supplyCenters"].(map[string]any) {
					if n == c.nation && !homes[p] && !occupied[p] {
						if sc != "" {
							t.Fatalf("two candidate SCs %s %s", sc, p)
						}
						sc = p
					}
				}
			}
			if sc == "" || homes[sc] || occupied[sc] || st["supplyCenters"].(map[string]any)[sc] != c.nation {
				t.Fatalf("fixture has no empty owned non-home SC for %s (%q)", c.nation, sc)
			}
			roots := map[string]bool{}
			for _, p := range treePaths(legalTree(t, id, c.nation)) {
				roots[base(p[0])] = true
			}
			if roots[sc] != c.offered {
				t.Fatalf("build at %s offered = %v, want %v (offered at %v)", sc, roots[sc], c.offered, roots)
			}
			if c.home != "" && !roots[c.home] {
				t.Fatalf("control: no build at the empty home SC %s (offered at %v)", c.home, roots)
			}
			res := submit(t, id, c.nation, [][]string{{sc, "Build", "Army"}})
			if ok := res["accepted"] == 1.0; ok != c.offered {
				t.Fatalf("submit build at %s: %v", sc, res)
			}
			if c.offered {
				st = callObj(t, "Advance", id)["state"].(map[string]any)
				found := false
				for _, x := range list(st["units"]) {
					u := x.(map[string]any)
					found = found || (u["province"] == sc && u["nation"] == c.nation)
				}
				if !found {
					t.Fatalf("no %s unit at %s after Advance", c.nation, sc)
				}
			}
		})
	}
}

// advanceUntil calls Advance until cond holds for the state (at most 200 calls).
func advanceUntil(t *testing.T, id string, st map[string]any, cond func(map[string]any) bool) map[string]any {
	t.Helper()
	for i := 0; !cond(st); i++ {
		if i > 200 || st["finished"].(bool) {
			t.Fatalf("condition never held, at %s", phaseStr(st["phase"]))
		}
		st = callObj(t, "Advance", id)["state"].(map[string]any)
	}
	return st
}

// VAL-VAR-019: on every new map a bot game saved at its 4th phase (and, for hundred and
// treatyofverdun, at an Adjustment phase) survives Save(Load(save)) byte for byte, and one more
// Advance after Load gives the same Save as the game that was not reloaded.
func TestSaveLoadRoundTripOnNewMaps(t *testing.T) {
	type point struct {
		name string
		cond func(st map[string]any, history int) bool
	}
	fourth := point{"4th phase", func(_ map[string]any, history int) bool { return history >= 3 }}
	adjustment := point{"adjustment", func(st map[string]any, history int) bool {
		_, _, typ := phaseOf(st["phase"])
		return typ == "Adjustment" && history > 0
	}}
	for _, v := range newIDs {
		points := []point{fourth}
		if v == "hundred" || v == "treatyofverdun" {
			points = append(points, adjustment)
		}
		for _, p := range points {
			t.Run(v+"/"+p.name, func(t *testing.T) {
				id, st := newGame(t, fmt.Sprintf(`{"variant":%q,"seed":1,"human":"","botLevel":"normal"}`, v))
				for i := 0; ; i++ {
					save := callObj(t, "Save", id)
					if p.cond(st, len(list(save["history"]))) {
						break
					}
					if i > 300 || st["finished"].(bool) {
						t.Fatalf("never reached %s", p.name)
					}
					st = callObj(t, "Advance", id)["state"].(map[string]any)
				}
				save := mustCall(t, "Save", id)
				id2, _ := loadSave(t, save)
				if again := mustCall(t, "Save", id2); again != save {
					t.Fatalf("Save(Load(save)) differs at %s", phaseStr(st["phase"]))
				}
				mustCall(t, "Advance", id)
				mustCall(t, "Advance", id2)
				if a, b := mustCall(t, "Save", id), mustCall(t, "Save", id2); a != b {
					t.Fatalf("Advance after Load differs from the uninterrupted game at %s", phaseStr(st["phase"]))
				}
			})
		}
	}
}

// VAL-VAR-020: on every new map and on pure, a bot-only game at level normal plays to the end
// without errors; the owned SCs never exceed totalSCs, and the build-anywhere maps see builds.
func TestBotGamesFinishOnEveryMap(t *testing.T) {
	byID, _ := variantsByID(t)
	for _, v := range append(append([]string(nil), newIDs...), "pure") {
		t.Run(v, func(t *testing.T) {
			total := int(byID[v]["totalSCs"].(float64))
			id, st := newGame(t, fmt.Sprintf(`{"variant":%q,"seed":1,"human":"","botLevel":"normal"}`, v))
			built, first := 0, ""
			for calls := 0; !st["finished"].(bool); calls++ {
				if calls > 5000 {
					t.Fatal("no end after 5000 Advance calls")
				}
				adv := callObj(t, "Advance", id)
				for _, x := range list(adv["phases"]) {
					ph := x.(map[string]any)
					if first == "" {
						first = phaseStr(ph["phase"])
					}
					built += len(list(ph["built"]))
					for _, o := range list(ph["orders"]) {
						if r := o.(map[string]any)["result"]; r == "invalid" {
							t.Fatalf("%s: invalid bot order %v", phaseStr(ph["phase"]), o)
						}
					}
				}
				st = adv["state"].(map[string]any)
				sum := 0
				for _, n := range st["scCounts"].(map[string]any) {
					sum += int(n.(float64))
				}
				if sum > total {
					t.Fatalf("%s: %d SCs owned of %d", phaseStr(st["phase"]), sum, total)
				}
			}
			if st["winner"] == "" && st["draw"] != true {
				t.Fatalf("finished without winner or draw: %v", st)
			}
			if st["draw"] == true {
				if y, _, _ := phaseOf(st["phase"]); y <= int(byID[v]["lastYear"].(float64)) {
					t.Fatalf("draw at %d, before the end of lastYear", y)
				}
			}
			if v == "civilwar" && first != "Spring 1860 Adjustment" {
				t.Fatalf("first phase %s", first)
			}
			if (v == "treatyofverdun" || v == "hundred") && built == 0 {
				t.Fatal("no bot build")
			}
			if _, err := calls["Advance"](id); err == nil || !strings.HasPrefix(err.Error(), "finished: ") {
				t.Fatalf("Advance on a finished game: %v", err)
			}
		})
	}
}
