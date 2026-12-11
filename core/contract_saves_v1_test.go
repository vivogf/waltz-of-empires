package core_test

import (
	"encoding/json"
	"flag"
	"fmt"
	"hash/fnv"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
)

// Frozen v1 save fixtures (testdata/saves/v1/*.json). They were written once from the recipes
// below and must never be regenerated: they stand for save files that users already have on
// their phones. Their expected State and continuation live in testdata/saves/expected/; only
// those files may be rewritten, with `go test . -run TestSaveFixturesV1 -update-saves`, after
// an intended change of the State or PhaseReport shape.

var updateSaves = flag.Bool("update-saves", false, "rewrite testdata/saves/expected from the frozen v1 save fixtures")

var (
	savesV1Dir       = filepath.Join("testdata", "saves", "v1")
	savesExpectedDir = filepath.Join("testdata", "saves", "expected")
)

// continuationSteps is how many Advance calls the expected continuation of a fixture holds.
const continuationSteps = 4

// saveRecipe is how a v1 fixture was produced: a new game played with humanPolicy until the
// first state where stop holds; with pending the human then submits its orders before Save.
type saveRecipe struct {
	name    string
	cfg     string
	stop    func(st map[string]any) bool
	pending bool
}

func phaseIs(year int, season, typ string) func(st map[string]any) bool {
	return func(st map[string]any) bool {
		y, s, ty := phaseOf(st["phase"])
		return y == year && s == season && ty == typ
	}
}

func retreatWithDislodged(st map[string]any) bool {
	_, _, typ := phaseOf(st["phase"])
	return typ == "Retreat" && len(list(st["dislodged"])) > 0
}

func adjustmentWith(builds, disbands bool) func(st map[string]any) bool {
	return func(st map[string]any) bool {
		if _, _, typ := phaseOf(st["phase"]); typ != "Adjustment" {
			return false
		}
		var b, d bool
		for _, v := range st["adjustments"].(map[string]any) {
			b = b || v.(float64) > 0
			d = d || v.(float64) < 0
		}
		return (!builds || b) && (!disbands || d)
	}
}

var saveRecipes = []saveRecipe{
	{"classical_england_s1902m_pending", `{"variant":"classical","seed":11,"human":"England","botLevel":"random"}`, phaseIs(1902, "Spring", "Movement"), true},
	{"classical_england_retreat_pending", `{"variant":"classical","seed":7,"human":"England","botLevel":"random"}`, retreatWithDislodged, true},
	{"classical_england_disband_pending", `{"variant":"classical","seed":3,"human":"England","botLevel":"random"}`, adjustmentWith(true, true), true},
	{"classical_england_build_pending", `{"variant":"classical","seed":8,"human":"England","botLevel":"random"}`, adjustmentWith(true, true), true},
	{"classical_bots_retreat", `{"variant":"classical","seed":9,"human":"","botLevel":"random"}`, retreatWithDislodged, false},
	{"classical_bots_adjustment", `{"variant":"classical","seed":6,"human":"","botLevel":"random"}`, adjustmentWith(true, true), false},
	{"pure_bots_adjustment", `{"variant":"pure","seed":3,"human":"","botLevel":"random"}`, adjustmentWith(true, false), false},
}

// humanPolicy picks one order per root of the tree, spread over the root's paths by a hash
// of the phase and the root, and at most maxOrders of them. It is deterministic and, unlike
// always taking the first path, makes the human gain and lose units.
func humanPolicy(t *testing.T, id, nation string) [][]string {
	t.Helper()
	lo := callObj(t, "LegalOrders", id, nation)
	byRoot := map[string][][]string{}
	var roots []string
	for _, p := range treePaths(lo["tree"].(map[string]any)) {
		if _, ok := byRoot[p[0]]; !ok {
			roots = append(roots, p[0])
		}
		byRoot[p[0]] = append(byRoot[p[0]], p)
	}
	res := [][]string{}
	for _, r := range roots {
		if len(res) >= int(lo["maxOrders"].(float64)) {
			break
		}
		h := fnv.New32a()
		fmt.Fprintf(h, "%s|%s", phaseStr(lo["phase"]), r)
		res = append(res, byRoot[r][int(h.Sum32()%uint32(len(byRoot[r])))])
	}
	return res
}

// humanOf returns the cfg's human nation.
func humanOf(t *testing.T, cfg string) string {
	t.Helper()
	return obj(t, cfg)["human"].(string)
}

// playRecipe plays the recipe's game uninterrupted up to its stop and returns the game id.
func playRecipe(t *testing.T, r saveRecipe) string {
	t.Helper()
	human := humanOf(t, r.cfg)
	id, st := newGame(t, r.cfg)
	for i := 0; !r.stop(st); i++ {
		if i == 300 || st["finished"].(bool) {
			t.Fatalf("%s: no stop before %s", r.name, phaseStr(st["phase"]))
		}
		if human != "" {
			submit(t, id, human, humanPolicy(t, id, human))
		}
		st = callObj(t, "Advance", id)["state"].(map[string]any)
	}
	if r.pending {
		if res := submit(t, id, human, humanPolicy(t, id, human)); res["accepted"].(float64) == 0 {
			t.Fatalf("%s: no pending order accepted", r.name)
		}
	}
	return id
}

// continuation advances a game continuationSteps times (the human uses humanPolicy, except in
// the first step, which uses the orders already pending) and returns each step's
// {"phases","state"} without gameId and botThinkMs.
func continuation(t *testing.T, id, human string) []any {
	t.Helper()
	var steps []any
	for i := 0; i < continuationSteps; i++ {
		if callObj(t, "State", id)["finished"].(bool) {
			break
		}
		if human != "" && i > 0 {
			submit(t, id, human, humanPolicy(t, id, human))
		}
		adv := callObj(t, "Advance", id)
		st := adv["state"].(map[string]any)
		delete(st, "gameId")
		steps = append(steps, map[string]any{"phases": phasesWithoutTimes(list(adv["phases"])), "state": st})
	}
	return steps
}

type savesExpected struct {
	State        map[string]any `json:"state"`
	Continuation []any          `json:"continuation"`
}

func readFixture(t *testing.T, name string) string {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join(savesV1Dir, name+".json"))
	if err != nil {
		t.Fatal(err)
	}
	return strings.TrimRight(string(raw), "\n")
}

// roundTrip decodes and re-encodes JSON, so values compare like the files they came from.
func roundTrip(t *testing.T, v any) any {
	t.Helper()
	var out any
	if err := json.Unmarshal([]byte(toJSON(t, v)), &out); err != nil {
		t.Fatal(err)
	}
	return out
}

// withoutStrengthLists drops the report lists added after the expected continuations were
// frozen; testdata/saves stays byte-identical, and contract_strength_test.go covers the lists.
func withoutStrengthLists(step any) any {
	for _, p := range list(step.(map[string]any)["phases"]) {
		for _, k := range []string{"strengths", "holds", "supports"} {
			delete(p.(map[string]any), k)
		}
	}
	return step
}

// VAL-SAVE-007: every committed v1 fixture loads, gives the committed State, continues with
// the committed phases and states, and the next Save has the current format version.
func TestSaveFixturesV1(t *testing.T) {
	entries, err := os.ReadDir(savesV1Dir)
	if err != nil {
		t.Fatal(err)
	}
	if len(entries) != len(saveRecipes) {
		t.Fatalf("%d files in %s, %d recipes", len(entries), savesV1Dir, len(saveRecipes))
	}
	saveFormat := callObj(t, "Version")["saveFormat"]
	for _, r := range saveRecipes {
		t.Run(r.name, func(t *testing.T) {
			raw := readFixture(t, r.name)
			if obj(t, raw)["version"] != 1.0 {
				t.Fatalf("fixture version %v, want 1", obj(t, raw)["version"])
			}
			id, st := loadSave(t, raw)
			delete(st, "gameId")
			if saveFormat == 1.0 {
				if again := mustCall(t, "Save", id); again != raw {
					t.Fatal("format is still 1, but Save(Load(fixture)) differs from the fixture")
				}
			}
			got := savesExpected{State: st, Continuation: continuation(t, id, humanOf(t, r.cfg))}
			if len(got.Continuation) == 0 {
				t.Fatal("fixture game is finished; it must advance")
			}
			if v := callObj(t, "Save", id)["version"]; v != saveFormat {
				t.Fatalf("Save after continuing has version %v, want %v", v, saveFormat)
			}
			path := filepath.Join(savesExpectedDir, r.name+".json")
			if *updateSaves {
				if err := os.MkdirAll(savesExpectedDir, 0o755); err != nil {
					t.Fatal(err)
				}
				if err := os.WriteFile(path, []byte(normaliseFixture(t, toJSON(t, got))), 0o644); err != nil {
					t.Fatal(err)
				}
				return
			}
			var want savesExpected
			readJSON(t, path, &want)
			if g := roundTrip(t, got.State); !reflect.DeepEqual(g, roundTrip(t, want.State)) {
				t.Fatalf("loaded State differs from %s:\n%s", path, toJSON(t, g))
			}
			for i := range max(len(got.Continuation), len(want.Continuation)) {
				if i >= len(got.Continuation) || i >= len(want.Continuation) {
					t.Fatalf("continuation has %d steps, %s has %d", len(got.Continuation), path, len(want.Continuation))
				}
				if g := withoutStrengthLists(roundTrip(t, got.Continuation[i])); !reflect.DeepEqual(g, roundTrip(t, want.Continuation[i])) {
					t.Fatalf("continuation step %d differs from %s:\n%s", i, path, toJSON(t, g))
				}
			}
		})
	}
}

// The fixtures are real games: replaying each recipe uninterrupted gives the fixture (while
// the format is still 1) and continues exactly like the loaded fixture.
func TestSaveFixturesV1AreUninterruptedPlay(t *testing.T) {
	saveFormat := callObj(t, "Version")["saveFormat"]
	for _, r := range saveRecipes {
		t.Run(r.name, func(t *testing.T) {
			raw := readFixture(t, r.name)
			id := playRecipe(t, r)
			if saveFormat == 1.0 {
				if s := mustCall(t, "Save", id); s != raw {
					t.Fatalf("replayed game differs from the fixture:\n%s", s)
				}
			}
			loaded, _ := loadSave(t, raw)
			human := humanOf(t, r.cfg)
			if a, b := continuation(t, id, human), continuation(t, loaded, human); !reflect.DeepEqual(a, b) {
				t.Fatal("loaded fixture continues differently from uninterrupted play")
			}
			if a, b := mustCall(t, "Save", id), mustCall(t, "Save", loaded); a != b {
				t.Fatal("final saves differ")
			}
		})
	}
}

// The fixtures cover what users will have on disk: pending human orders in Movement, Retreat
// and Adjustment phases, dislodged units, builds and disbands, and a second variant.
func TestSaveFixturesV1Coverage(t *testing.T) {
	seen := map[string]bool{}
	for _, r := range saveRecipes {
		s := obj(t, readFixture(t, r.name))
		_, _, typ := phaseOf(s["phase"])
		if len(s["pendingOrders"].(map[string]any)) > 0 {
			seen["pending "+typ] = true
		}
		if len(s["dislodgeds"].(map[string]any)) > 0 {
			seen["dislodged"] = true
		}
		if len(list(s["history"])) > 0 {
			seen["history"] = true
		}
		seen["variant "+s["variant"].(string)] = true
	}
	for _, want := range []string{"pending Movement", "pending Retreat", "pending Adjustment", "dislodged", "history", "variant classical", "variant pure"} {
		if !seen[want] {
			t.Fatalf("no fixture with %s (have %v)", want, seen)
		}
	}
}

// VAL-SAVE-001: at Spring 1902 Movement the save has the architecture §3.3 keys and the
// version reported by Version().
func TestSaveFormatAtSpring1902(t *testing.T) {
	id, _ := newGame(t, `{"variant":"classical","seed":1,"human":"England","botLevel":"random"}`)
	advanceTo(t, id, 1902, "Spring")
	s := callObj(t, "Save", id)
	if y, season, typ := phaseOf(s["phase"]); y != 1902 || season != "Spring" || typ != "Movement" {
		t.Fatalf("save at %s", phaseStr(s["phase"]))
	}
	if s["version"] != callObj(t, "Version")["saveFormat"] {
		t.Fatalf("version %v, Version().saveFormat %v", s["version"], callObj(t, "Version")["saveFormat"])
	}
	want := []string{"botLevels", "bounces", "control", "dislodgeds", "dislodgers", "draw", "finished", "history", "human",
		"pendingOrders", "phase", "seed", "supplyCenters", "units", "variant", "version", "winner"}
	if got := keys(s); !reflect.DeepEqual(got, want) {
		t.Fatalf("save keys %v, want %v", got, want)
	}
}

// Save → Load round trip in the middle of a Retreat and an Adjustment phase with the human's
// orders already submitted: the save is byte-identical and both games continue alike.
func TestSaveLoadMidRetreatAndAdjustment(t *testing.T) {
	for _, r := range saveRecipes {
		if !r.pending {
			continue
		}
		t.Run(r.name, func(t *testing.T) {
			id := playRecipe(t, r)
			s := mustCall(t, "Save", id)
			loaded, st := loadSave(t, s)
			if again := mustCall(t, "Save", loaded); again != s {
				t.Fatal("Save(Load(S)) differs from S")
			}
			if !reflect.DeepEqual(st["pendingOrders"], callObj(t, "State", id)["pendingOrders"]) {
				t.Fatalf("pending orders lost: %v", st["pendingOrders"])
			}
			human := humanOf(t, r.cfg)
			if a, b := continuation(t, id, human), continuation(t, loaded, human); !reflect.DeepEqual(a, b) {
				t.Fatal("continuations differ")
			}
		})
	}
}
