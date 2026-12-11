package game

import (
	"fmt"
	"testing"

	"greatpowers/core/variants"
)

// staticShareLimit bounds the share of Hold and support-hold orders among all Movement orders
// of an all-normal game, and lateShareLimit the share over its last 4 years (few orders on
// Hundred, where one turn is 5 years). An attacking normal bot plays about 1-10 % on these
// games (13 % in the last Hundred turn of seed 2, as before the hard level); a model that
// overrated staying home froze the board at 17-86 % and drew Hundred and WWII at the year cap.
const (
	staticShareLimit = 0.12
	lateShareLimit   = 0.15
)

// TestNormalBotKeepsAttacking guards against a normal bot that holds instead of attacking.
// All-normal games: Hundred seeds 1-3 and WWII seed 1 to the end must end in a solo before the
// year cap; those and classical seeds 2-6 to 1908 and ancientmediterranean seed 3 to year 8 must
// keep the static share (Hold plus support-hold) of Movement orders under staticShareLimit
// over the whole game and under lateShareLimit over its last 4 years.
func TestNormalBotKeepsAttacking(t *testing.T) {
	type run struct {
		variant string
		seed    int64
		years   int // years played after the start year; 0 plays to the end of the game
		solo    bool
	}
	runs := []run{
		{"hundred", 1, 0, true},
		{"hundred", 2, 0, true},
		{"hundred", 3, 0, true},
		{"wwii", 1, 0, true},
		{"ancientmediterranean", 3, 7, false},
	}
	for seed := int64(2); seed <= 6; seed++ {
		runs = append(runs, run{"classical", seed, 7, false})
	}
	for _, run := range runs {
		t.Run(fmt.Sprintf("%s/seed%d", run.variant, run.seed), func(t *testing.T) {
			t.Parallel()
			e, ok := variants.Get(run.variant)
			if !ok {
				t.Fatalf("no variant %s", run.variant)
			}
			g, err := New("t", e, Config{Variant: run.variant, Seed: run.seed, BotLevel: LevelNormal})
			if err != nil {
				t.Fatal(err)
			}
			last := g.State.Phase().Year() + run.years
			reps := playUntil(t, g, func(g *Game) bool {
				return run.years == 0 || g.State.Phase().Year() <= last
			})
			end := g.State.Phase().Year()
			orders, static, lateOrders, lateStatic := 0, 0, 0, 0
			for _, r := range reps {
				if r.Phase.Type != "Movement" {
					continue
				}
				late := r.Phase.Year > end-4
				for _, o := range r.Orders {
					st := o.Order[1] == "Hold" || o.Order[1] == "Support" && len(o.Order) == 4 && o.Order[2] == o.Order[3]
					orders++
					if late {
						lateOrders++
					}
					if st {
						static++
						if late {
							lateStatic++
						}
					}
				}
			}
			share := float64(static) / float64(max(orders, 1))
			lateShare := float64(lateStatic) / float64(max(lateOrders, 1))
			t.Logf("static %d of %d Movement orders (%.1f%%), last 4 years %.1f%%, finished %v winner %q at %d",
				static, orders, 100*share, 100*lateShare, g.Finished, g.Winner, end)
			if orders == 0 {
				t.Fatal("no Movement orders")
			}
			if share >= staticShareLimit || lateShare >= lateShareLimit {
				t.Errorf("static share %.1f%% (limit %.0f%%), last 4 years %.1f%% (limit %.0f%%)",
					100*share, 100*staticShareLimit, 100*lateShare, 100*lateShareLimit)
			}
			if run.solo && (!g.Finished || g.Winner == "") {
				t.Errorf("no solo: finished %v winner %q at %d", g.Finished, g.Winner, end)
			}
		})
	}
}
