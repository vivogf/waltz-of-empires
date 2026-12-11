package core_test

import (
	"bytes"
	"encoding/json"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"testing"
)

// Scenario saves in testdata/scenarios/ are crafted from NewGame saves by the edits below
// (this list is the only scenario mechanism; the order-entry recipes live in scenarios_test.go).
// `go test . -run TestScenarioFixtures -update` rewrites them; without -update the test fails
// when a committed file differs from what the edits produce, or a stale file is left over.
//
// Every save is also copied byte-identically to the Android androidTest assets and to the
// :shared jvmTest resources (<name>.save.json), with the Load and LegalOrders(human) outputs
// replayed by the Kotlin fake engine (<name>.load.json, <name>.legal.json; gameId normalised).
// F-START has no save file; only its NewGame-shaped load and LegalOrders outputs are exported.
//
// A scenario with an expected outcome (expect != nil, the turn-animation scenarios) also gets
// testdata/scenario-reports/<name>.json = {"submit": orders submitted after Load, "advance":
// the Advance output} and the same Advance output as <name>.advance.json in the jvmTest
// resources (gameId and botThinkMs normalised), unless expectMove names it as one of the
// spec's moves (then that move file carries it). TestScenarioOutcomes checks each outcome by
// hand; corecli's TestScenarioReports replays every report file with `submit` and `advance`.
//
// A spec's moves are scripted Readys of the human (the order-entry scenarios): each loads the
// save afresh, submits its orders for the human and calls Advance; <name>.advance-<key>.json
// holds the orders, the Advance output and the human's next LegalOrders (null when the game
// is finished). The Kotlin fake engine replays the move whose orders equal the last Submit.

type scenarioSpec struct {
	file  string
	cfg   string
	about string
	edit  func(t *testing.T, save map[string]any)
	// play, if set, runs on the loaded edited save before its Save becomes the fixture.
	play func(t *testing.T, id string)
	// submit holds orders per nation that are submitted after Load, before the expected
	// Advance (orders that must not be pending in the save itself).
	submit map[string][][]string
	// expect checks the Advance output of the committed save (after submit).
	expect func(t *testing.T, adv map[string]any)
	// moves are scripted Readys of the human, exported as <name>.advance-<key>.json.
	moves []scenarioMove
	// expectMove, if set, exports the expected Ready (submit holds only the human's orders)
	// as the move with this key instead of <name>.advance.json: one jvm file per Ready.
	expectMove string
}

// scenarioMove is one scripted Ready on a scenario: the human's orders, then Advance.
type scenarioMove struct {
	key    string
	orders [][]string
}

// ownNeutralSC gives nation the first SC (sorted) that is nobody's home SC and has no unit.
func ownNeutralSC(t *testing.T, variant, nation string, save map[string]any) {
	t.Helper()
	g := callObj(t, "GraphJSON", variant)
	home := map[string]bool{}
	for _, ps := range g["homeSCs"].(map[string]any) {
		for _, p := range strs(ps) {
			home[p] = true
		}
	}
	units := save["units"].(map[string]any)
	occupied := map[string]bool{}
	for p := range units {
		occupied[base(p)] = true
	}
	scs := strs(g["scs"])
	sort.Strings(scs)
	for _, p := range scs {
		if !home[p] && !occupied[p] {
			save["supplyCenters"].(map[string]any)[p] = nation
			return
		}
	}
	t.Fatalf("%s: no empty neutral SC", variant)
}

var scenarioSpecs = append(orderEntryScenarioSpecs, []scenarioSpec{
	{
		file:  "f-build-anywhere-treatyofverdun.json",
		cfg:   `{"variant":"treatyofverdun","seed":1,"human":"West Francia","botLevel":"normal"}`,
		about: "Fall 843 Adjustment; start units; West Francia also owns the first empty neutral SC, so it may build once",
		edit: func(t *testing.T, save map[string]any) {
			save["phase"] = phaseObj(843, "Fall", "Adjustment")
			ownNeutralSC(t, "treatyofverdun", "West Francia", save)
		},
	},
	{
		file:  "f-build-anywhere-hundred.json",
		cfg:   `{"variant":"hundred","seed":1,"human":"England","botLevel":"normal"}`,
		about: "1430 Year Adjustment; start units; England also owns the first empty neutral SC, so it may build once",
		edit: func(t *testing.T, save map[string]any) {
			save["phase"] = phaseObj(1430, "Year", "Adjustment")
			ownNeutralSC(t, "hundred", "England", save)
		},
	},
	{
		file:  "f-build-anywhere-classical.json",
		cfg:   `{"variant":"classical","seed":1,"human":"England","botLevel":"normal"}`,
		about: "Fall 1901 Adjustment; F lon moved to nth, England owns bel: one build allowed, only at the empty home SC lon",
		edit: func(t *testing.T, save map[string]any) {
			save["phase"] = phaseObj(1901, "Fall", "Adjustment")
			units := save["units"].(map[string]any)
			units["nth"] = units["lon"]
			delete(units, "lon")
			save["supplyCenters"].(map[string]any)["bel"] = "England"
		},
	},
}...)

func init() { scenarioSpecs = append(scenarioSpecs, animationScenarioSpecs...) }

var (
	scenarioAssetDir  = filepath.Join("..", "android", "androidApp", "src", "androidTest", "assets", "scenarios")
	scenarioJvmDir    = filepath.Join("..", "android", "shared", "src", "jvmTest", "resources", "scenarios")
	scenarioReportDir = filepath.Join("testdata", "scenario-reports")
	// The committed v1 save fixtures (testdata/saves/v1) are also pushed to the app by the S5
	// instrumented tests, so the Android side reads the exact files the core tests load.
	savesV1AssetDir = filepath.Join("..", "android", "androidApp", "src", "androidTest", "assets", "saves", "v1")
)

// scenarioAdvance loads a scenario save, submits the spec's orders and returns the Advance
// output.
func scenarioAdvance(t *testing.T, s scenarioSpec, save string) string {
	t.Helper()
	id, _ := loadSave(t, save)
	for _, nation := range sortedKeys(s.submit) {
		res := submit(t, id, nation, s.submit[nation])
		if int(res["accepted"].(float64)) != len(s.submit[nation]) {
			t.Fatalf("%s: %s orders refused: %v", s.file, nation, res)
		}
	}
	return mustCall(t, "Advance", id)
}

func sortedKeys[V any](m map[string]V) []string {
	res := make([]string, 0, len(m))
	for k := range m {
		res = append(res, k)
	}
	sort.Strings(res)
	return res
}

// scenarioExports builds every scenario and returns directory → file name → content.
func scenarioExports(t *testing.T) map[string]map[string]string {
	t.Helper()
	core := filepath.Join("testdata", "scenarios")
	out := map[string]map[string]string{core: {}, scenarioAssetDir: {}, scenarioJvmDir: {}, scenarioReportDir: {}, savesV1AssetDir: {}}
	jvm := func(name, id, human string) {
		load := toJSON(t, map[string]any{"gameId": id, "state": callObj(t, "State", id)})
		out[scenarioJvmDir][name+".load.json"] = normaliseFixture(t, load)
		out[scenarioJvmDir][name+".legal.json"] = normaliseFixture(t, mustCall(t, "LegalOrders", id, human))
	}
	for _, s := range scenarioSpecs {
		id, _ := newGame(t, s.cfg)
		save := callObj(t, "Save", id)
		s.edit(t, save)
		// Load normalises the edited save; its Save is the fixture.
		id2, _ := loadSave(t, toJSON(t, save))
		if s.play != nil {
			s.play(t, id2)
		}
		got := mustCall(t, "Save", id2) + "\n"
		name := strings.TrimSuffix(s.file, ".json")
		out[core][s.file] = got
		out[scenarioAssetDir][s.file] = got
		out[scenarioJvmDir][name+".save.json"] = got
		human := humanOf(t, s.cfg)
		jvm(name, id2, human)
		for _, m := range scenarioMoves(t, s, human) {
			out[scenarioJvmDir][name+".advance-"+m.key+".json"] = normaliseFixture(t, toJSON(t, scenarioMoveExport(t, got, human, m)))
		}
		if s.expect != nil {
			adv := normaliseFixture(t, scenarioAdvance(t, s, got))
			if s.expectMove == "" {
				out[scenarioJvmDir][name+".advance.json"] = adv
			}
			orders := map[string][][]string{}
			for n, o := range s.submit {
				orders[n] = o
			}
			report := normaliseFixture(t, toJSON(t, map[string]any{
				"about": s.about, "submit": orders, "advance": json.RawMessage(adv),
			}))
			var buf bytes.Buffer
			if err := json.Indent(&buf, []byte(report), "", " "); err != nil {
				t.Fatal(err)
			}
			out[scenarioReportDir][s.file] = buf.String()
		}
	}
	start, _ := newGame(t, gameCfg(1, "England"))
	jvm("f-start", start, "England")
	v1, err := os.ReadDir(savesV1Dir)
	if err != nil {
		t.Fatalf("read %s: %v", savesV1Dir, err)
	}
	for _, e := range v1 {
		if !strings.HasSuffix(e.Name(), ".json") {
			continue
		}
		b, err := os.ReadFile(filepath.Join(savesV1Dir, e.Name()))
		if err != nil {
			t.Fatal(err)
		}
		out[savesV1AssetDir][e.Name()] = string(b)
	}
	return out
}

// scenarioMoves is s.moves plus, with expectMove, the expected Ready as a move of the human.
func scenarioMoves(t *testing.T, s scenarioSpec, human string) []scenarioMove {
	t.Helper()
	if s.expectMove == "" {
		return s.moves
	}
	orders, ok := s.submit[human]
	if !ok || len(s.submit) != 1 {
		t.Fatalf("%s: expectMove needs submit orders of the human %s only, got %v", s.file, human, s.submit)
	}
	return append([]scenarioMove{{key: s.expectMove, orders: orders}}, s.moves...)
}

// scenarioMoveExport loads save, submits m.orders for human (all must be accepted) and advances.
func scenarioMoveExport(t *testing.T, save, human string, m scenarioMove) map[string]any {
	t.Helper()
	id, _ := loadSave(t, save)
	orders := m.orders
	if orders == nil {
		orders = [][]string{}
	}
	if res := submit(t, id, human, orders); int(res["accepted"].(float64)) != len(orders) {
		t.Fatalf("%s: submit %v", m.key, res)
	}
	adv := callObj(t, "Advance", id)
	var legal any
	if !adv["state"].(map[string]any)["finished"].(bool) {
		legal = callObj(t, "LegalOrders", id, human)
	}
	return map[string]any{"orders": orders, "advance": adv, "legal": legal}
}

func TestScenarioFixtures(t *testing.T) {
	for dir, files := range scenarioExports(t) {
		for name, content := range files {
			path := filepath.Join(dir, name)
			if *update {
				if err := os.MkdirAll(dir, 0o755); err != nil {
					t.Fatal(err)
				}
				if err := os.WriteFile(path, []byte(content), 0o644); err != nil {
					t.Fatal(err)
				}
				continue
			}
			got, err := os.ReadFile(path)
			if err != nil {
				t.Fatalf("%v (run `go test . -run TestScenarioFixtures -update`)", err)
			}
			if string(got) != content {
				t.Fatalf("%s differs from its recipe (run `go test . -run TestScenarioFixtures -update`)", path)
			}
		}
		entries, err := os.ReadDir(dir)
		if err != nil {
			t.Fatal(err)
		}
		for _, e := range entries {
			if _, ok := files[e.Name()]; ok {
				continue
			}
			if !*update {
				t.Fatalf("stale scenario file %s in %s", e.Name(), dir)
			}
			if err := os.Remove(filepath.Join(dir, e.Name())); err != nil {
				t.Fatal(err)
			}
		}
	}
}
