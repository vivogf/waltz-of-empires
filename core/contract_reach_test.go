package core_test

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"

	"greatpowers/core/internal/game"
	"greatpowers/core/variants"
)

// TestExportReachFixtures writes, per variant, its graph and the direct moves the engine
// allows each unit of a few positions: the start, two Movement phases of a bot-only game, and
// "every node": an army on every land province and a fleet on every sea node (each coast of a
// split coast such as spa/nc, stp/sc, bul/ec on its own).
// The app's EnemyReach (the outline shown when the player taps another power's unit) is
// checked against them by EnemyReachAllMapsTest. The engine's answer is godip's move generator
// (orders.PossibleMovesUnit) with convoys off; the order lists call it with convoys on.
// Without -update the test fails when a file is missing or stale.

var reachDir = filepath.Join("..", "android", "shared", "src", "jvmTest", "resources", "reach")

type reachUnit struct {
	Province string   `json:"province"`
	Nation   string   `json:"nation"`
	Type     string   `json:"type"`
	Moves    []string `json:"moves"`
}

type reachPosition struct {
	Phase string      `json:"phase"`
	Units []reachUnit `json:"units"`
}

type reachFixture struct {
	Variant   string          `json:"variant"`
	Graph     json.RawMessage `json:"graph"`
	Positions []reachPosition `json:"positions"`
}

// directMoves are the base provinces a unit can reach without a convoy.
func directMoves(v godip.Validator, typ, at string) []string {
	seen := map[string]bool{}
	res := []string{}
	for _, p := range orders.PossibleMovesUnit(v, godip.UnitType(typ), godip.Province(at), false, false, nil) {
		if b := string(p.Super()); !seen[b] {
			seen[b] = true
			res = append(res, b)
		}
	}
	sort.Strings(res)
	return res
}

func reachUnits(v godip.Validator, units []game.UnitView) []reachUnit {
	res := []reachUnit{}
	for _, u := range units {
		res = append(res, reachUnit{u.Province, u.Nation, u.Type, directMoves(v, u.Type, u.Province)})
	}
	return res
}

// botMovementUnits plays a bot-only game and returns the units of its 3rd and 5th Movement phases.
func botMovementUnits(t *testing.T, variant string) []reachPosition {
	t.Helper()
	id, st := newGame(t, fmt.Sprintf(`{"variant":%q,"seed":11,"human":"","botLevel":"easy"}`, variant))
	var res []reachPosition
	movements := 0
	for i := 0; i < 40 && len(res) < 2; i++ {
		if fin, _ := st["finished"].(bool); fin {
			break
		}
		if _, _, typ := phaseOf(st["phase"]); typ == "Movement" {
			movements++
			if movements == 3 || movements == 5 {
				var units []game.UnitView
				if err := json.Unmarshal([]byte(toJSON(t, st["units"])), &units); err != nil {
					t.Fatal(err)
				}
				res = append(res, reachPosition{Phase: phaseStr(st["phase"]), Units: units2reach(units)})
			}
		}
		st = callObj(t, "Advance", id)["state"].(map[string]any)
	}
	if len(res) < 2 {
		t.Fatalf("%s: %d bot Movement positions, want 2", variant, len(res))
	}
	return res
}

// units2reach keeps the units only; their moves are filled by the caller's validator.
func units2reach(units []game.UnitView) []reachUnit {
	res := []reachUnit{}
	for _, u := range units {
		res = append(res, reachUnit{Province: u.Province, Nation: u.Nation, Type: u.Type})
	}
	return res
}

// everyNodeUnits places an army on every land province and a fleet on every node a fleet can
// stand on: a sea or coastal province without split coasts, or one coast of a split coast.
func everyNodeUnits(g godip.Graph) []game.UnitView {
	split := map[godip.Province]bool{}
	for _, p := range g.Provinces() {
		if p.Super() != p {
			split[p.Super()] = true
		}
	}
	res := []game.UnitView{}
	for _, p := range sortProvinces(g.Provinces()) {
		flags := g.Flags(p)
		if p.Super() == p && flags[godip.Land] {
			res = append(res, game.UnitView{Province: string(p), Nation: "-", Type: string(godip.Army)})
		}
		if flags[godip.Sea] && !split[p] {
			res = append(res, game.UnitView{Province: string(p), Nation: "-", Type: string(godip.Fleet)})
		}
	}
	return res
}

func sortProvinces(ps []godip.Province) []godip.Province {
	out := append([]godip.Province(nil), ps...)
	sort.Slice(out, func(i, j int) bool { return out[i] < out[j] })
	return out
}

func buildReachFixture(t *testing.T, e *variants.Entry) string {
	t.Helper()
	start, err := game.StartState(e)
	if err != nil {
		t.Fatal(err)
	}
	f := reachFixture{Variant: e.ID, Graph: json.RawMessage(mustCall(t, "GraphJSON", e.ID))}
	f.Positions = append(f.Positions, reachPosition{Phase: "start", Units: reachUnits(start, game.SortedUnits(start.Units()))})
	f.Positions = append(f.Positions, reachPosition{Phase: "every node", Units: reachUnits(start, everyNodeUnits(start.Graph()))})
	for _, p := range botMovementUnits(t, e.ID) {
		// The moves depend on the graph only, so the start state serves as the validator.
		for i, u := range p.Units {
			p.Units[i].Moves = directMoves(start, u.Type, u.Province)
		}
		f.Positions = append(f.Positions, p)
	}
	raw, err := json.Marshal(f)
	if err != nil {
		t.Fatal(err)
	}
	return string(raw) + "\n"
}

func TestExportReachFixtures(t *testing.T) {
	if *update {
		if err := os.MkdirAll(reachDir, 0o755); err != nil {
			t.Fatal(err)
		}
	}
	for _, e := range variants.All() {
		got := buildReachFixture(t, e)
		path := filepath.Join(reachDir, "reach_"+e.ID+".json")
		if *update {
			if err := os.WriteFile(path, []byte(got), 0o644); err != nil {
				t.Fatal(err)
			}
			continue
		}
		want, err := os.ReadFile(path)
		if err != nil {
			t.Fatalf("%s: %v (run with -update)", path, err)
		}
		if string(want) != got {
			t.Fatalf("%s is stale (run with -update)", path)
		}
	}
}
