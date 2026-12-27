package game

import (
	"reflect"
	"strings"
	"testing"

	"greatpowers/core/variants"
	"greatpowers/core/variants/sengoku8"

	"github.com/zond/godip"
)

func sengokuGame(t *testing.T) *Game {
	t.Helper()
	entry, ok := variants.Get(sengoku8.ID)
	if !ok {
		t.Fatal("Sengoku 8 missing from registry")
	}
	g, err := New("japan", entry, Config{Human: "Asakura", BotLevel: "random", Seed: 7})
	if err != nil {
		t.Fatal(err)
	}
	return g
}

func TestSengokuSaveRoundTripAndNeutralValidation(t *testing.T) {
	g := sengokuGame(t)
	assertRoundTrip := func(f SaveFile) {
		t.Helper()
		restored, err := FromSave(g.ID, g.Entry, f)
		if err != nil || !reflect.DeepEqual(f, restored.Save()) {
			t.Fatalf("save round-trip failed: %v", err)
		}
	}
	assertRoundTrip(g.Save())

	// Spring removal does not transfer the centre. A player can capture the
	// centre only after the fall ownership update. Persist this intermediate state.
	withoutGarrison := g.Save()
	delete(withoutGarrison.Units, "min")
	assertRoundTrip(withoutGarrison)

	for _, tc := range []struct {
		name, field string
		mutate      func(*SaveFile)
	}{
		{"neutral army outside garrison", "units[aki]", func(f *SaveFile) {
			f.Units["aki"] = SaveUnit{Nation: string(godip.Neutral), Type: string(godip.Army)}
		}},
		{"neutral fleet at garrison", "units[hiz]", func(f *SaveFile) {
			f.Units["hiz"] = SaveUnit{Nation: string(godip.Neutral), Type: string(godip.Fleet)}
		}},
		{"neutral owner at ordinary centre", "supplyCenters[ina]", func(f *SaveFile) {
			f.SupplyCenters["ina"] = string(godip.Neutral)
		}},
		{"neutral in retreat", "dislodgeds[hiz]", func(f *SaveFile) {
			f.Phase.Type = string(godip.Retreat)
			f.Dislodgeds["hiz"] = f.Units["hiz"]
			delete(f.Units, "hiz")
		}},
		{"neutral winner", "winner", func(f *SaveFile) {
			f.Finished, f.Winner = true, string(godip.Neutral)
		}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			f := g.Save()
			tc.mutate(&f)
			if _, err := FromSave(g.ID, g.Entry, f); err == nil || !strings.Contains(err.Error(), tc.field) {
				t.Fatalf("expected invalid %s, got %v", tc.field, err)
			}
		})
	}
}

func TestSengokuSoloNeedsTwentyFiveCentres(t *testing.T) {
	g := sengokuGame(t)
	centres := g.State.Graph().AllSCs()
	for _, p := range centres[:24] {
		g.State.SetSC(p, g.Human)
	}
	// Replace the starting owners so the two Asakura homes cannot add to the count.
	for _, p := range centres[24:] {
		g.State.SetSC(p, "Oda")
	}
	g.checkEnd()
	if g.Finished {
		t.Fatal("24 centres ended the game")
	}
	g.State.SetSC(centres[24], g.Human)
	g.checkEnd()
	if !g.Finished || g.Winner != g.Human {
		t.Fatalf("25 centres did not win: %s", g.Winner)
	}
}

func TestSengokuPlaysAndRestoresHistoryThroughWinter(t *testing.T) {
	g := sengokuGame(t)
	for turn := 0; turn < 8 && g.State.Phase().Year() == 1570; turn++ {
		if _, err := g.Advance(); err != nil {
			t.Fatal(err)
		}
		f := g.Save()
		restored, err := FromSave(g.ID, g.Entry, f)
		if err != nil {
			t.Fatal(err)
		}
		replay, err := restored.Replay(-1)
		if err != nil || replay.Diverged || replay.Before == nil {
			t.Fatalf("history could not be restored: %v, diverged %v", err, replay.Diverged)
		}
		g = restored
	}
	if g.State.Phase().Year() != 1571 {
		t.Fatalf("opening year did not complete: %v", g.State.Phase())
	}
}

func TestSengokuMultiYearHeuristicBotSimulation(t *testing.T) {
	entry, ok := variants.Get(sengoku8.ID)
	if !ok {
		t.Fatal("Sengoku 8 missing from registry")
	}
	g, err := New("japan-sim", entry, Config{BotLevel: LevelNormal, Seed: 42})
	if err != nil {
		t.Fatal(err)
	}
	const maxPhases = 20
	phases := 0
	removedNeutrals := map[godip.Province]bool{}
	for phases < maxPhases && !g.Finished {
		if _, err := g.Advance(); err != nil {
			t.Fatalf("phase %d (%v) failed: %v", phases, g.State.Phase(), err)
		}
		phases++
		// Verify neutral invariants and zero respawns every single phase.
		presentNeutrals := map[godip.Province]bool{}
		for p, u := range g.State.Units() {
			if u.Nation == godip.Neutral {
				if u.Type != godip.Army || !sengoku8.NeutralGarrison(p) {
					t.Fatalf("phase %d: invalid neutral unit %v at %s", phases, u, p)
				}
				if removedNeutrals[p] {
					t.Fatalf("phase %d: neutral garrison %s respawned", phases, p)
				}
				presentNeutrals[p] = true
			}
		}
		for _, gp := range []godip.Province{"hiz", "bug", "izm", "biz", "yas", "min", "mus"} {
			if !presentNeutrals[gp] {
				removedNeutrals[gp] = true
			}
		}
		for p, u := range g.State.Dislodgeds() {
			if u.Nation == godip.Neutral {
				t.Fatalf("phase %d: neutral unit in retreat at %s", phases, p)
			}
		}
		for p, owner := range g.State.SupplyCenters() {
			if owner == godip.Neutral && !sengoku8.NeutralGarrison(p) {
				t.Fatalf("phase %d: neutral owns non-garrison SC %s", phases, p)
			}
		}
		f := g.Save()
		restored, err := FromSave(g.ID, g.Entry, f)
		if err != nil {
			t.Fatalf("phase %d: FromSave failed: %v", phases, err)
		}
		if !reflect.DeepEqual(f, restored.Save()) {
			t.Fatalf("phase %d: save round-trip mismatch", phases)
		}
		replay, err := restored.Replay(-1)
		if err != nil || replay.Diverged || replay.Before == nil {
			t.Fatalf("phase %d: replay failed: err=%v diverged=%v", phases, err, replay.Diverged)
		}
		g = restored
	}
	if phases < 16 {
		t.Fatalf("expected >= 16 phases, got %d (finished=%v)", phases, g.Finished)
	}
	if g.State.Phase().Year() < 1573 {
		t.Fatalf("simulation did not advance past 1572: %v (finished=%v)", g.State.Phase(), g.Finished)
	}
}
