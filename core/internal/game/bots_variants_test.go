package game

import (
	"testing"

	"greatpowers/core/variants"
)

// VAL-BOT-024 (hard, second seed): a bot-only hard game on every registered variant, seed 2,
// for the start year plus 4 more (Hundred: 20 more, one turn is 5 years), has no invalid order
// and at least one Adjustment phase. The root package's TestProductBotPlaysEveryVariant plays
// easy and normal with seeds 1-2 and hard with seed 1 through the API; this test covers hard
// seed 2 here, where the variants run in parallel (the API serialises games behind one mutex).
func TestHardPlaysEveryVariant(t *testing.T) {
	for _, e := range variants.All() {
		t.Run(e.ID, func(t *testing.T) {
			t.Parallel()
			g, err := New("t", e, Config{Variant: e.ID, Seed: 2, BotLevel: LevelHard})
			if err != nil {
				t.Fatal(err)
			}
			years := 4
			if e.ID == "hundred" {
				years = 20
			}
			last := g.State.Phase().Year() + years
			reps := playUntil(t, g, func(g *Game) bool { return g.State.Phase().Year() <= last })
			invalid, adjust := 0, 0
			for _, r := range reps {
				if r.Phase.Type == "Adjustment" {
					adjust++
				}
				for _, o := range r.Orders {
					if o.Result == ResultInvalid {
						invalid++
					}
				}
			}
			t.Logf("%s hard seed 2: %d phases, %d invalid, %d adjustment", e.ID, len(reps), invalid, adjust)
			if invalid > 0 || adjust == 0 {
				t.Fatalf("%s hard seed 2: %d invalid orders, %d adjustment phases", e.ID, invalid, adjust)
			}
		})
	}
}
