package core_test

import (
	"os"
	"reflect"
	"testing"
)

func TestVeyrnelLoadsItch20SaveWithHistory(t *testing.T) {
	const path = "testdata/veyrnel_itch20_after_turn.json"
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	id, state := loadSave(t, string(raw))
	if state["variant"] != "veyrnel" {
		t.Fatalf("loaded variant %v, want veyrnel", state["variant"])
	}
	if got := phaseStr(state["phase"]); got != "Fall 3018 Movement" {
		t.Fatalf("loaded phase %s, want Fall 3018 Movement", got)
	}
	var want map[string]any
	readJSON(t, path, &want)
	if got := callObj(t, "Save", id); !reflect.DeepEqual(got, want) {
		t.Fatal("load changed the itch20 save")
	}
	replay := replayTurn(t, id, 0)
	if replay["diverged"] != false || replay["before"] == nil {
		t.Fatalf("could not replay first turn from itch20 save: %v", replay)
	}
	for label, start := range map[string]map[string]any{
		"itch20 replay": replay["before"].(map[string]any),
		"new game":      callObj(t, "NewGame", `{"variant":"veyrnel","seed":42,"human":"","botLevel":"random"}`)["state"].(map[string]any),
	} {
		units := unitMap(t, start["units"])
		armies := 0
		for _, unit := range list(start["units"]) {
			if unit.(map[string]any)["type"] == "Army" {
				armies++
			}
		}
		if len(units) != 18 || armies != 16 || units["dol"] != "Orsent Fleet" || units["hav"] != "Seymora Fleet" {
			t.Fatalf("%s: want 16 armies, Orsent fleet at dol and Seymora fleet at hav; got %v", label, units)
		}
	}
}
