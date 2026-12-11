package core_test

import (
	"fmt"
	"math/rand"
	"reflect"
	"sort"
	"strings"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/classical"

	"greatpowers/core/bot/heuristic"
	"greatpowers/core/internal/game"
)

var botLevels = []string{"random", "easy", "normal", "hard"}

// advanceToFall1901 advances a fresh game until the phase is Fall 1901 (or later).
func advanceToFall1901(t *testing.T, id string, st map[string]any) map[string]any {
	t.Helper()
	for i := 0; i < 10; i++ {
		if y, s, _ := phaseOf(st["phase"]); y > 1901 || s == "Fall" {
			return st
		}
		st = callObj(t, "Advance", id)["state"].(map[string]any)
	}
	t.Fatalf("no Fall 1901 after 10 Advance calls")
	return nil
}

// VAL-BOT-006: NewGame accepts the four levels, a bot-only game reaches Fall 1901, and
// Save.botLevels maps every non-human nation to the level.
func TestBotLevelsAcceptedAndSaved(t *testing.T) {
	for _, level := range botLevels {
		for _, human := range []string{"", "England"} {
			id, st := newGame(t, fmt.Sprintf(`{"variant":"classical","seed":7,"human":%q,"botLevel":%q}`, human, level))
			if human == "" {
				st = advanceToFall1901(t, id, st)
			}
			got := callObj(t, "Save", id)["botLevels"].(map[string]any)
			want := map[string]any{}
			for _, n := range classicalNations {
				if n != human {
					want[n] = level
				}
			}
			if !reflect.DeepEqual(got, want) {
				t.Fatalf("level %s human %q: botLevels %v, want %v", level, human, got, want)
			}
			t.Logf("level %s human %q: phase %s, botLevels %v", level, human, phaseStr(st["phase"]), got)
		}
	}
}

// ordersByNation groups a PhaseReport's orders as sorted "tokens" strings per nation.
func ordersByNation(rep map[string]any) map[string][]string {
	res := map[string][]string{}
	for _, x := range list(rep["orders"]) {
		o := x.(map[string]any)
		n := o["nation"].(string)
		res[n] = append(res[n], strings.Join(tokens(o["order"]), " "))
	}
	for _, l := range res {
		sort.Strings(l)
	}
	return res
}

func firstReport(t *testing.T, cfg string) (string, map[string]any) {
	t.Helper()
	id, _ := newGame(t, cfg)
	return id, list(callObj(t, "Advance", id)["phases"])[0].(map[string]any)
}

// VAL-BOT-007: botLevels {"France":"hard"} changes only France: the Spring 1901 orders of
// every other nation are identical, and the save records hard for France only.
func TestBotLevelsOverrideOnlyThatNation(t *testing.T) {
	idA, repA := firstReport(t, `{"variant":"classical","seed":21,"human":"","botLevel":"normal"}`)
	idB, repB := firstReport(t, `{"variant":"classical","seed":21,"human":"","botLevel":"normal","botLevels":{"France":"hard"}}`)
	if phaseStr(repA["phase"]) != "Spring 1901 Movement" {
		t.Fatalf("first phase %s", phaseStr(repA["phase"]))
	}
	a, b := ordersByNation(repA), ordersByNation(repB)
	for _, n := range classicalNations {
		if n == "France" {
			t.Logf("France: normal %v / hard %v", a[n], b[n])
			continue
		}
		if !reflect.DeepEqual(a[n], b[n]) {
			t.Fatalf("%s orders differ: %v vs %v", n, a[n], b[n])
		}
	}
	for id, france := range map[string]string{idA: "normal", idB: "hard"} {
		levels := callObj(t, "Save", id)["botLevels"].(map[string]any)
		for _, n := range classicalNations {
			want := "normal"
			if n == "France" {
				want = france
			}
			if levels[n] != want {
				t.Fatalf("%s: botLevels %v", id, levels)
			}
		}
	}
}

// VAL-BOT-008 (b): the orders of Advance at level normal are exactly the product bot's
// orders for the derived decision seed, and they differ from level random.
func TestNormalLevelIsProductBot(t *testing.T) {
	const seed = 5
	_, rep := firstReport(t, fmt.Sprintf(`{"variant":"classical","seed":%d,"human":"","botLevel":"normal"}`, seed))
	_, repRandom := firstReport(t, fmt.Sprintf(`{"variant":"classical","seed":%d,"human":"","botLevel":"random"}`, seed))
	got := ordersByNation(rep)
	v := classical.ClassicalVariant
	s, err := v.Start()
	if err != nil {
		t.Fatal(err)
	}
	want := map[string][]string{}
	for _, nat := range v.Nations {
		rng := rand.New(rand.NewSource(game.DecisionSeed(seed, s.Phase(), nat, "normal")))
		for _, o := range heuristic.Normal(v.Parser).Orders(s, nat, rng) {
			if n, err := o.Validate(s); err != nil || n != nat {
				t.Fatalf("%s: invalid order %v: %v", nat, game.OrderTokens(o), err)
			}
			want[string(nat)] = append(want[string(nat)], strings.Join(game.OrderTokens(o), " "))
		}
		sort.Strings(want[string(nat)])
	}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("Advance orders %v\ndirect bot orders %v", got, want)
	}
	if reflect.DeepEqual(got, ordersByNation(repRandom)) {
		t.Fatal("normal and random give the same Spring 1901 orders")
	}
}

// playBotGame plays a bot-only game through the API until the year passes until (or the end)
// and returns every PhaseReport.
func playBotGame(t *testing.T, cfg string, until int) []map[string]any {
	t.Helper()
	id, st := newGame(t, cfg)
	var reps []map[string]any
	for i := 0; i < 1000; i++ {
		if st["finished"].(bool) {
			break
		}
		if y, _, _ := phaseOf(st["phase"]); y > until {
			break
		}
		out, err := callErr("Advance", id)
		if err != nil {
			t.Fatalf("%s: Advance: %v", cfg, err)
		}
		res := obj(t, out)
		for _, p := range list(res["phases"]) {
			reps = append(reps, p.(map[string]any))
		}
		st = res["state"].(map[string]any)
	}
	return reps
}

func callErr(name string, args ...string) (string, error) { return calls[name](args...) }

var britain = map[string]bool{"cly": true, "edi": true, "lvp": true, "lon": true, "wal": true, "yor": true}

// englishConvoy returns the first successful convoy of an English army to the continent.
func englishConvoy(reps []map[string]any) string {
	for _, rep := range reps {
		success := map[string]bool{}
		for _, x := range list(rep["orders"]) {
			o := x.(map[string]any)
			if o["result"] == "success" {
				success[tokens(o["order"])[0]] = true
			}
		}
		for _, x := range list(rep["moves"]) {
			m := x.(map[string]any)
			to := strings.Split(m["to"].(string), "/")[0]
			if m["nation"] == "England" && m["type"] == "Army" && len(list(m["via"])) > 0 &&
				!britain[to] && success[m["from"].(string)] {
				return fmt.Sprintf("%s: %s -> %s via %v", phaseStr(rep["phase"]), m["from"], m["to"], m["via"])
			}
		}
	}
	return ""
}

// VAL-BOT-023: the product bot convoys. Level normal (seeds 1-20 to 1910) and level hard
// (seeds 1-10 to 1908) each have a game where an English army reaches the continent by a
// successful convoy.
//
// The hard games are expensive (and the API serialises games), so the hard run stops at the
// first seed that convoys; the assertion only needs one such game per level.
func TestProductBotsUseConvoys(t *testing.T) {
	for _, run := range []struct {
		level        string
		seeds, until int
		firstOnly    bool
	}{{"normal", 20, 1910, false}, {"hard", 10, 1908, true}} {
		found, played := 0, 0
		for seed := 1; seed <= run.seeds; seed++ {
			reps := playBotGame(t, fmt.Sprintf(`{"variant":"classical","seed":%d,"human":"","botLevel":%q}`, seed, run.level), run.until)
			played++
			if c := englishConvoy(reps); c != "" {
				found++
				t.Logf("%s seed %d: %s", run.level, seed, c)
				if run.firstOnly {
					break
				}
			}
		}
		t.Logf("%s: %d of %d games played with a successful English convoy to the continent", run.level, found, played)
		if found == 0 {
			t.Fatalf("%s: no English army convoyed to the continent", run.level)
		}
	}
}

// VAL-BOT-024: every registered variant (at S4 exactly classical and pure; since S6 all 13)
// x easy/normal/hard x seeds {1,2}: a bot-only game runs 5 game-years from the variant's
// start (or to its end) with no error, no invalid order, and at least one Adjustment phase.
// Hard seed 2 runs in internal/game (TestHardPlaysEveryVariant, variants in parallel): the
// API serialises games behind one mutex and the hard games are the slowest part of this package.
func TestProductBotPlaysEveryVariant(t *testing.T) {
	ids := []string{}
	startYear := map[string]int{}
	for _, v := range list(callObj(t, "Variants")["variants"]) {
		m := v.(map[string]any)
		id := m["id"].(string)
		ids = append(ids, id)
		startYear[id] = int(m["startPhase"].(map[string]any)["year"].(float64))
	}
	sort.Strings(ids)
	for _, want := range []string{"classical", "pure"} {
		if i := sort.SearchStrings(ids, want); i == len(ids) || ids[i] != want {
			t.Fatalf("registered variants %v lack %s", ids, want)
		}
	}
	for _, id := range ids {
		for _, level := range []string{"easy", "normal", "hard"} {
			for seed := 1; seed <= 2; seed++ {
				if level == "hard" && seed == 2 {
					continue
				}
				years := 4 // the start year plus 4 more: 5 game-years
				if id == "hundred" {
					years = 20 // one Hundred turn is 5 years
				}
				reps := playBotGame(t, fmt.Sprintf(`{"variant":%q,"seed":%d,"human":"","botLevel":%q}`, id, seed, level), startYear[id]+years)
				invalid, adjust := 0, 0
				for _, rep := range reps {
					if _, _, typ := phaseOf(rep["phase"]); typ == string(godip.Adjustment) {
						adjust++
					}
					for _, x := range list(rep["orders"]) {
						if x.(map[string]any)["result"] == "invalid" {
							invalid++
						}
					}
				}
				t.Logf("%s %s seed %d: %d phases, %d invalid, %d adjustment", id, level, seed, len(reps), invalid, adjust)
				if invalid > 0 || adjust == 0 {
					t.Fatalf("%s %s seed %d: %d invalid orders, %d adjustment phases", id, level, seed, invalid, adjust)
				}
			}
		}
	}
}

// On pure (one army per power, every province adjacent) an army cannot dislodge a holder
// alone, so a move succeeds only when its target moves away too. The bot must still attack
// rather than hold forever: over normal bot-only games (seeds 1-20 to 1905) at least one has
// a successful move and an SC changing owner.
func TestProductBotMovesOnPure(t *testing.T) {
	gamesWithMoves, moves, changes := 0, 0, 0
	for seed := 1; seed <= 20; seed++ {
		reps := playBotGame(t, fmt.Sprintf(`{"variant":"pure","seed":%d,"human":"","botLevel":"normal"}`, seed), 1905)
		m := 0
		for _, rep := range reps {
			m += len(list(rep["moves"]))
			changes += len(list(rep["scChanges"]))
		}
		if m > 0 {
			gamesWithMoves++
		}
		moves += m
	}
	t.Logf("pure normal: %d of 20 games with a successful move, %d moves, %d SC changes", gamesWithMoves, moves, changes)
	if gamesWithMoves == 0 || changes == 0 {
		t.Fatal("bots never move successfully on pure")
	}
}
