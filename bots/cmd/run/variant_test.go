package main

import (
	"testing"

	"dipbots/engine"
	"greatpowers/core/variants"
)

func TestVariantSelectionAndProductGames(t *testing.T) {
	for _, entry := range variants.All() {
		t.Run(entry.ID, func(t *testing.T) {
			v, cap, err := selectVariant("prodaa", entry.ID, 0)
			if err != nil {
				t.Fatal(err)
			}
			st, err := v.Start()
			if err != nil {
				t.Fatal(err)
			}
			want := entry.EffectiveLastYear(st.Phase().Year())
			if entry.ID == "classical" {
				want = 1915
			}
			if cap != want {
				t.Fatalf("cap %d want %d", cap, want)
			}
			m, err := newMatch("prodaa", "normal", v, 1, 20, 10, 1)
			if err != nil {
				t.Fatal(err)
			}
			res, err := engine.Play(v, m.botsFor(0), 1, st.Phase().Year())
			if err != nil {
				t.Fatal(err)
			}
			if len(res.Phases) == 0 {
				t.Fatal("no phases played")
			}
		})
	}
}

func TestVariantSelectionRejectsInvalidRuns(t *testing.T) {
	for _, tc := range []struct {
		exp, id string
		year    int
	}{
		{"prodaa", "missing", 0}, {"aa", "hundred", 0},
		{"prodaa", "coldwar", 1915}, {"prodaa", "northseawars", -1},
	} {
		if _, _, err := selectVariant(tc.exp, tc.id, tc.year); err == nil {
			t.Fatalf("accepted %+v", tc)
		}
	}
}
