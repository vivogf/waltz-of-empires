package core_test

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"testing"

	"greatpowers/core/variants"
)

// TestExportScoresFixtures writes, per variant, the first eight states of a bot-only game (fewer
// when it ends sooner): the start and the state after each Advance, an Adjustment phase among
// them on every map that has one so early (pure has none: every centre is a home centre). The
// app's power scores table (the counts of every power, PowerScoresTest) is checked against
// them. The game id is blanked, so the files do not change between runs.
// Without -update the test fails when a file is missing or stale.

var scoresDir = filepath.Join("..", "android", "shared", "src", "jvmTest", "resources", "scores")

type scoresFixture struct {
	Variant string           `json:"variant"`
	States  []map[string]any `json:"states"`
}

func buildScoresFixture(t *testing.T, e *variants.Entry) string {
	t.Helper()
	id, st := newGame(t, fmt.Sprintf(`{"variant":%q,"seed":11,"human":"","botLevel":"easy"}`, e.ID))
	f := scoresFixture{Variant: e.ID}
	for len(f.States) < 8 {
		st["gameId"] = ""
		f.States = append(f.States, st)
		if fin, _ := st["finished"].(bool); fin {
			break
		}
		st = callObj(t, "Advance", id)["state"].(map[string]any)
	}
	raw, err := json.Marshal(f)
	if err != nil {
		t.Fatal(err)
	}
	return string(raw) + "\n"
}

func TestExportScoresFixtures(t *testing.T) {
	if *update {
		if err := os.MkdirAll(scoresDir, 0o755); err != nil {
			t.Fatal(err)
		}
	}
	for _, e := range variants.All() {
		got := buildScoresFixture(t, e)
		path := filepath.Join(scoresDir, "scores_"+e.ID+".json")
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
