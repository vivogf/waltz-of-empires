package game

import (
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"math/rand"
	"reflect"
	"sort"
	"strings"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"

	"greatpowers/core/bot/heuristic"
	"greatpowers/core/bot/search"
	"greatpowers/core/variants"
)

// VAL-BOT-009: every product-bot order is legal in every phase type. Bot-only classical games
// (easy and normal: seeds 1-10 to 1910; hard: seeds 1-5 to 1906). In every phase each bot
// nation's orders (BotFor with the decision seed, exactly what Advance would ask for) must be
// root-to-leaf paths of its LegalOrders tree, one per province, builds <= balance and
// disbands <= |balance|; they are submitted and the phase is advanced, and no PhaseReport
// order may be invalid. Each level must produce Retreat orders, Builds and Disbands.
func TestBotOrdersLegalEveryLevel(t *testing.T) {
	e, _ := variants.Get("classical")
	for _, run := range []struct {
		level string
		seeds int64
		until int
	}{{LevelEasy, 10, 1910}, {LevelNormal, 10, 1910}, {LevelHard, 5, 1906}} {
		t.Run(run.level, func(t *testing.T) {
			t.Parallel()
			count := map[string]int{}
			violations := 0
			fail := func(format string, args ...any) {
				violations++
				t.Errorf(format, args...)
			}
			for seed := int64(1); seed <= run.seeds; seed++ {
				g, err := New("t", e, Config{Variant: "classical", Seed: seed, BotLevel: run.level})
				if err != nil {
					t.Fatal(err)
				}
				for !g.Finished && g.State.Phase().Year() <= run.until {
					s := g.State
					ph := s.Phase()
					typ := ph.Type()
					for _, nat := range e.SortedNations() {
						tv := g.LegalTree(nat)
						if typ != godip.Movement && len(tv.Tree) == 0 {
							continue
						}
						rng := rand.New(rand.NewSource(DecisionSeed(seed, ph, nat, run.level)))
						var list [][]string
						used := map[godip.Province]bool{}
						builds, disbands := 0, 0
						for _, adj := range BotFor(run.level, e.Variant).Orders(s, nat, rng) {
							tok := OrderTokens(adj)
							if !tv.Tree.Has(tok) {
								fail("seed %d %s %s: %v is not a LegalOrders path", seed, ph, nat, tok)
							}
							base := godip.Province(tok[0]).Super()
							if used[base] {
								fail("seed %d %s %s: two orders for %s", seed, ph, nat, base)
							}
							used[base] = true
							switch {
							case typ == godip.Adjustment && adj.Type() == godip.Build:
								builds++
								count["Build"]++
							case typ == godip.Adjustment && adj.Type() == godip.Disband:
								disbands++
								count["Disband"]++
							default:
								count[string(typ)]++
							}
							list = append(list, tok)
						}
						if typ == godip.Adjustment {
							_, _, balance := orders.AdjustmentStatus(s, nat)
							if builds > max(balance, 0) || disbands > max(-balance, 0) {
								fail("seed %d %s %s: %d builds, %d disbands, balance %d", seed, ph, nat, builds, disbands, balance)
							}
						}
						if len(list) > 0 {
							if sv := g.Submit(nat, list); sv.Accepted != len(list) {
								fail("seed %d %s %s: Submit accepted %d of %d: %+v", seed, ph, nat, sv.Accepted, len(list), sv.Results)
							}
						}
					}
					adv, err := g.Advance()
					if err != nil {
						t.Fatal(err)
					}
					for _, rep := range adv.Phases {
						for _, o := range rep.Orders {
							if o.Result == ResultInvalid {
								fail("seed %d %s: invalid order %s %v", seed, ph, o.Nation, o.Order)
							}
						}
					}
				}
			}
			t.Logf("%s: orders checked: Movement %d, Retreat %d, Build %d, Disband %d; %d violations",
				run.level, count["Movement"], count["Retreat"], count["Build"], count["Disband"], violations)
			if count["Retreat"] == 0 || count["Build"] == 0 || count["Disband"] == 0 {
				t.Fatalf("%s: coverage %v lacks a phase type", run.level, count)
			}
		})
	}
}

// VAL-BOT-014: on the positions of 5 bot-only normal classical games to 1905 the hard bot's
// Movement orders differ from the normal bot's orders in some positions.
func TestHardDiffersFromNormal(t *testing.T) {
	e, _ := variants.Get("classical")
	v := e.Variant
	type result struct{ decisions, differ int }
	results := make([]result, 5)
	t.Run("games", func(t *testing.T) {
		for i := range results {
			seed := int64(i + 1)
			t.Run(fmt.Sprint("seed", seed), func(t *testing.T) {
				t.Parallel()
				g, err := New("t", e, Config{Variant: "classical", Seed: seed, BotLevel: LevelNormal})
				if err != nil {
					t.Fatal(err)
				}
				hard := search.Hard(v)
				for !g.Finished && g.State.Phase().Year() <= 1905 {
					s := g.State
					ph := s.Phase()
					if ph.Type() == godip.Movement {
						for _, nat := range e.SortedNations() {
							normal := heuristic.Normal(v.Parser).Tokens(s, nat, rand.New(rand.NewSource(DecisionSeed(seed, ph, nat, LevelNormal))))
							if len(normal) == 0 {
								continue
							}
							h := hard.Tokens(s, nat, rand.New(rand.NewSource(DecisionSeed(seed, ph, nat, LevelHard))))
							results[i].decisions++
							if key(h) != key(normal) {
								results[i].differ++
							}
						}
					}
					if _, err := g.Advance(); err != nil {
						t.Fatal(err)
					}
				}
			})
		}
	})
	total := result{}
	for _, r := range results {
		total.decisions += r.decisions
		total.differ += r.differ
	}
	t.Logf("differ %d of %d (hard vs normal Movement decisions, 5 normal games to 1905)", total.differ, total.decisions)
	if total.decisions == 0 || total.differ == 0 {
		t.Fatal("the hard bot always plays the normal bot's orders")
	}
}

// playUntil advances g while keep(g) holds and the game is not finished and returns every
// PhaseReport with botThinkMs (the only timing value, never saved) cleared.
func playUntil(t *testing.T, g *Game, keep func(*Game) bool) []PhaseReport {
	t.Helper()
	var reps []PhaseReport
	for i := 0; i < 1000 && !g.Finished && keep(g); i++ {
		adv, err := g.Advance()
		if err != nil {
			t.Fatal(err)
		}
		for _, r := range adv.Phases {
			r.BotThinkMs = nil
			reps = append(reps, r)
		}
	}
	return reps
}

func through1905(g *Game) bool { return g.State.Phase().Year() <= 1905 }

// saveJSON is the Save as the API returns it.
func saveJSON(t *testing.T, g *Game) string {
	t.Helper()
	s, err := Canonical(g.Save())
	if err != nil {
		t.Fatal(err)
	}
	return s
}

// VAL-BOT-010: for every product level two bot-only classical games with the same seed played
// to 1905 give byte-identical Save JSON and identical PhaseReports (orders and results of
// every phase; botThinkMs excluded, and it is not in the Save).
func TestSameSeedSameGameEveryLevel(t *testing.T) {
	e, _ := variants.Get("classical")
	for _, level := range []string{LevelEasy, LevelNormal, LevelHard} {
		t.Run(level, func(t *testing.T) {
			t.Parallel()
			var saves []string
			var reports [][]PhaseReport
			for run := 0; run < 2; run++ {
				g, err := New("t", e, Config{Variant: "classical", Seed: 42, BotLevel: level})
				if err != nil {
					t.Fatal(err)
				}
				reports = append(reports, playUntil(t, g, through1905))
				saves = append(saves, saveJSON(t, g))
			}
			if strings.Contains(saves[0], "botThinkMs") {
				t.Fatal("Save contains botThinkMs")
			}
			if saves[0] != saves[1] {
				t.Fatalf("%s: Saves differ", level)
			}
			if !reflect.DeepEqual(reports[0], reports[1]) {
				t.Fatalf("%s: PhaseReports differ", level)
			}
			t.Logf("%s same: %d phases, Save sha256 %x", level, len(reports[0]), sha256.Sum256([]byte(saves[0])))
		})
	}
}

// VAL-BOT-011: Save/Load in the middle of a bot-only game continues identically: a classical
// game played straight to 1905, and the same game saved at Fall 1902 Movement, loaded from the
// Save JSON into a new game and played on to 1905, end with byte-identical Saves (levels hard
// and easy).
func TestSaveLoadContinuesIdenticallyWithProductBots(t *testing.T) {
	e, _ := variants.Get("classical")
	for _, level := range []string{LevelHard, LevelEasy} {
		t.Run(level, func(t *testing.T) {
			t.Parallel()
			cfg := Config{Variant: "classical", Seed: 7, BotLevel: level}
			g, err := New("a", e, cfg)
			if err != nil {
				t.Fatal(err)
			}
			playUntil(t, g, through1905)
			x := saveJSON(t, g)

			g, err = New("b", e, cfg)
			if err != nil {
				t.Fatal(err)
			}
			playUntil(t, g, func(g *Game) bool {
				ph := g.State.Phase()
				return !(ph.Year() == 1902 && ph.Season() == godip.Fall && ph.Type() == godip.Movement)
			})
			if ph := g.State.Phase(); ph.Year() != 1902 || ph.Season() != godip.Fall || ph.Type() != godip.Movement {
				t.Fatalf("stopped at %s", ph)
			}
			var f SaveFile
			if err := json.Unmarshal([]byte(saveJSON(t, g)), &f); err != nil {
				t.Fatal(err)
			}
			loaded, err := FromSave("c", e, f)
			if err != nil {
				t.Fatal(err)
			}
			playUntil(t, loaded, through1905)
			if y := saveJSON(t, loaded); x != y {
				t.Fatalf("%s: straight and reloaded games differ", level)
			}
			t.Logf("%s: straight and saved/loaded at Fall 1902 Movement give the same Save (sha256 %x)", level, sha256.Sum256([]byte(x)))
		})
	}
}

// key identifies an order set regardless of order.
func key(c [][]string) string {
	ks := make([]string, len(c))
	for i, t := range c {
		ks[i] = strings.Join(t, " ")
	}
	sort.Strings(ks)
	return strings.Join(ks, ";")
}
