package game

import (
	"encoding/json"
	"fmt"
	"math/rand"
	"os"
	"path/filepath"
	"testing"

	"greatpowers/core/variants"
)

// liveTurn is what one Advance of a played game showed: the board it started on and its reports.
type liveTurn struct {
	before StateView
	phases []PhaseReport
}

// playBots plays a game where every nation, the human too, orders with the bot of level and
// records each Advance. The human submits its bot's orders, as a player would. A turn's board
// before is the State after the human's Submit, with pendingOrders empty as Replay gives it.
func playBots(t *testing.T, e *variants.Entry, human, level string, years int) (*Game, []liveTurn) {
	t.Helper()
	g, err := New("g1", e, Config{Variant: e.ID, Seed: 7, Human: human, BotLevel: level})
	if err != nil {
		t.Fatal(err)
	}
	var turns []liveTurn
	until := g.State.Phase().Year() + years
	for !g.Finished && g.State.Phase().Year() <= until {
		if g.Human != "" && len(g.LegalTree(g.Human).Tree) > 0 {
			ph := g.State.Phase()
			var tokens [][]string
			for _, adj := range BotFor(level, e.Variant).Orders(g.State, g.Human, rand.New(rand.NewSource(DecisionSeed(g.Seed, ph, g.Human, level)))) {
				tokens = append(tokens, OrderTokens(adj))
			}
			g.Submit(g.Human, tokens)
		}
		before := g.View()
		before.PendingOrders = map[string][][]string{}
		adv, err := g.Advance()
		if err != nil {
			t.Fatal(err)
		}
		turns = append(turns, liveTurn{before, adv.Phases})
	}
	return g, turns
}

func jsonOf(t *testing.T, v any) string {
	t.Helper()
	b, err := json.Marshal(v)
	if err != nil {
		t.Fatal(err)
	}
	return string(b)
}

func withoutThinkTime(ps []PhaseReport) []PhaseReport {
	out := make([]PhaseReport, len(ps))
	for i, p := range ps {
		p.BotThinkMs = map[string]int64{}
		out[i] = p
	}
	return out
}

// TestReplayMatchesAdvance: every turn Replay rebuilds from the history alone is the turn the
// game showed when it was played: the same reports field by field (bot think time aside) and
// the same board before it, on every map, with and without a human.
func TestReplayMatchesAdvance(t *testing.T) {
	for _, e := range variants.All() {
		for _, c := range []struct {
			human, level string
			years        int
		}{{string(e.Variant.Nations[0]), LevelRandom, 8}, {string(e.Variant.Nations[len(e.Variant.Nations)-1]), LevelEasy, 4}, {"", LevelRandom, 3}} {
			name := fmt.Sprintf("%s/%s/%q", e.ID, c.level, c.human)
			g, live := playBots(t, e, c.human, c.level, c.years)
			save := jsonOf(t, g.Save())
			for i, want := range live {
				got, err := g.Replay(i)
				if err != nil {
					t.Fatalf("%s turn %d: %v", name, i, err)
				}
				if got.Diverged || got.Turns != len(live) || got.Turn != i {
					t.Fatalf("%s turn %d: diverged %v, turn %d of %d, want %d", name, i, got.Diverged, got.Turn, got.Turns, len(live))
				}
				if a, b := jsonOf(t, got.Phases), jsonOf(t, withoutThinkTime(want.phases)); a != b {
					t.Fatalf("%s turn %d: reports differ\nreplay %s\nlive   %s", name, i, a, b)
				}
				if a, b := jsonOf(t, got.Before), jsonOf(t, want.before); a != b {
					t.Fatalf("%s turn %d: board before differs\nreplay %s\nlive   %s", name, i, a, b)
				}
			}
			if jsonOf(t, g.Save()) != save {
				t.Fatalf("%s: Replay changed the save", name)
			}
		}
	}
}

// TestReplayLast: turn -1 is the last turn, and a turn out of range is an error.
func TestReplayLast(t *testing.T) {
	e, _ := variants.Get("classical")
	g, live := playBots(t, e, "England", LevelRandom, 1)
	last, err := g.Replay(-1)
	if err != nil || last.Turn != len(live)-1 || last.Turns != len(live) {
		t.Fatalf("last: %+v %v", last.Turn, err)
	}
	for _, bad := range []int{len(live), -2} {
		if _, err := g.Replay(bad); err == nil {
			t.Fatalf("turn %d: no error", bad)
		}
	}
	fresh, _ := New("g2", e, Config{Variant: "classical", Seed: 1, Human: "England"})
	if v, err := fresh.Replay(-1); err != nil || v.Turns != 0 || len(v.Phases) != 0 {
		t.Fatalf("no history: %+v %v", v, err)
	}
}

// TestReplayCachesAndExtends: a Replay after more Advances goes on from the cached turns and
// still matches the live game.
func TestReplayCachesAndExtends(t *testing.T) {
	e, _ := variants.Get("classical")
	g, live := playBots(t, e, "France", LevelRandom, 1)
	if _, err := g.Replay(0); err != nil {
		t.Fatal(err)
	}
	before := g.View()
	adv, err := g.Advance()
	if err != nil {
		t.Fatal(err)
	}
	got, err := g.Replay(-1)
	if err != nil || got.Turns != len(live)+1 || got.Diverged {
		t.Fatalf("extended: %d turns, diverged %v, %v", got.Turns, got.Diverged, err)
	}
	if jsonOf(t, got.Phases) != jsonOf(t, withoutThinkTime(adv.Phases)) || jsonOf(t, got.Before) != jsonOf(t, before) {
		t.Fatal("extended turn differs from the live one")
	}
}

func loadFixture(t *testing.T, path string, edit ...func(*SaveFile)) *Game {
	t.Helper()
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	var f SaveFile
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatal(err)
	}
	for _, ed := range edit {
		ed(&f)
	}
	e, _ := variants.Get(f.Variant)
	g, err := FromSave("s1", e, f)
	if err != nil {
		t.Fatal(err)
	}
	return g
}

// TestReplaySaveFixtures: every frozen v1 save replays whole, without divergence, and the
// replayed phases are exactly its history.
func TestReplaySaveFixtures(t *testing.T) {
	files, _ := filepath.Glob("../../testdata/saves/v1/*.json")
	if len(files) == 0 {
		t.Fatal("no fixtures")
	}
	for _, path := range files {
		g := loadFixture(t, path)
		first, err := g.Replay(0)
		if err != nil {
			t.Fatal(err)
		}
		var phases []PhaseSummary
		for i := 0; i < first.Turns; i++ {
			v, err := g.Replay(i)
			if err != nil || v.Diverged || v.Before == nil {
				t.Fatalf("%s turn %d: diverged %v, %v", path, i, v.Diverged, err)
			}
			for _, p := range v.Phases {
				phases = append(phases, PhaseSummary{Phase: p.Phase, Orders: p.Orders, SCChanges: p.SCChanges})
			}
		}
		if jsonOf(t, phases) != jsonOf(t, g.History) {
			t.Fatalf("%s: replayed phases differ from the history", path)
		}
		t.Logf("%s: %d phases in %d turns", filepath.Base(path), len(phases), first.Turns)
	}
}

// TestReplayDiverges: a history the engine does not reproduce (a recorded result changed) is
// shown from its record, without a board, from the turn of the first wrong phase on; the
// turns before it still replay.
func TestReplayDiverges(t *testing.T) {
	e, _ := variants.Get("classical")
	g, live := playBots(t, e, "England", LevelRandom, 3)
	if len(live) < 4 {
		t.Fatalf("only %d turns", len(live))
	}
	at := 0
	for _, lt := range live[:2] {
		at += len(lt.phases)
	}
	g.History[at].Orders[0].Result = "bogus"
	for i := range live {
		v, err := g.Replay(i)
		if err != nil {
			t.Fatal(err)
		}
		if v.Turns != len(live) {
			t.Fatalf("turn %d: %d turns, want %d", i, v.Turns, len(live))
		}
		if want := i >= 2; v.Diverged != want || (v.Before == nil) != want {
			t.Fatalf("turn %d: diverged %v, board %v", i, v.Diverged, v.Before != nil)
		}
		if v.Diverged && len(v.Phases) > 0 && len(v.Phases[0].Moves) != 0 {
			t.Fatalf("turn %d: a diverged turn shows moves", i)
		}
	}
	if v, _ := g.Replay(2); v.Phases[0].Orders[0].Result != "bogus" {
		t.Fatal("a diverged turn must show the recorded orders")
	}
}

// TestReplayBoardMismatch: when every phase replays but the final board is not the game's (a
// hand-edited save), the last turn is diverged; the earlier ones, each checked against its
// recorded results, still replay.
func TestReplayBoardMismatch(t *testing.T) {
	g := loadFixture(t, "../../testdata/saves/v1/classical_england_s1902m_pending.json", func(f *SaveFile) {
		u := f.Units["lon"]
		u.Nation = "Turkey"
		f.Units["lon"] = u
		f.PendingOrders = nil
	})
	v, err := g.Replay(-1)
	if err != nil || !v.Diverged || v.Before != nil || v.Turns < 2 {
		t.Fatalf("last: diverged %v, %d turns, %v", v.Diverged, v.Turns, err)
	}
	for i := 0; i < v.Turns-1; i++ {
		if v, err := g.Replay(i); err != nil || v.Diverged || v.Before == nil {
			t.Fatalf("turn %d: diverged %v, %v", i, v.Diverged, err)
		}
	}
}
