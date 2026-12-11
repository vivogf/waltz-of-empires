package search

import (
	"fmt"
	"go/build"
	"hash/fnv"
	"math/rand"
	"os"
	"path/filepath"
	"reflect"
	"sort"
	"strings"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/state"
	"github.com/zond/godip/variants/classical"
	"github.com/zond/godip/variants/common"

	"greatpowers/core/bot"
	"greatpowers/core/bot/heuristic"
	"greatpowers/core/variants"
)

func seedOf(parts ...any) int64 {
	h := fnv.New64a()
	fmt.Fprint(h, parts...)
	return int64(h.Sum64())
}

func rngFor(s *state.State, nat godip.Nation, game int64) *rand.Rand {
	ph := s.Phase()
	return rand.New(rand.NewSource(seedOf(game, "|", ph.Year(), "|", ph.Season(), "|", ph.Type(), "|", nat)))
}

func variantNations(v common.Variant) []godip.Nation {
	ns := append([]godip.Nation(nil), v.Nations...)
	sort.Slice(ns, func(i, j int) bool { return ns[i] < ns[j] })
	return ns
}

// VAL-BOT-005 (a): the hard constructor wires the four roles of the search (own candidates,
// opponent model, rollout policy, scoring) to types of this package.
func TestHardWiresOwnRoles(t *testing.T) {
	h := Hard(classical.ClassicalVariant)
	roles := map[string]any{"candidates": h.Gen, "opponents": h.Opp, "rollout": h.Roll, "scoring": h.Eval}
	want := map[string]any{"candidates": Planner{}, "opponents": Planner{}, "rollout": Heuristic{}, "scoring": Value{}}
	for role, impl := range roles {
		typ := reflect.TypeOf(impl)
		if typ != reflect.TypeOf(want[role]) || typ.PkgPath() != "greatpowers/core/bot/search" {
			t.Fatalf("%s role is %v (%s)", role, typ, typ.PkgPath())
		}
		t.Logf("%s: %s.%s", role, typ.PkgPath(), typ.Name())
	}
	if h.Name() != "hard" || h.Candidates < 2 || h.Samples < 1 {
		t.Fatalf("hard: %s, %d candidates, %d samples", h.Name(), h.Candidates, h.Samples)
	}
}

// VAL-BOT-005 (b): the bot packages import only the standard library, godip and core.
func TestBotPackagesImportOnlyStdGodipCore(t *testing.T) {
	root, err := filepath.Abs("..")
	if err != nil {
		t.Fatal(err)
	}
	err = filepath.Walk(root, func(p string, fi os.FileInfo, err error) error {
		if err != nil || !fi.IsDir() {
			return err
		}
		pkg, err := build.ImportDir(p, 0)
		if err != nil {
			if _, ok := err.(*build.NoGoError); ok {
				return nil
			}
			return err
		}
		imports := append(append(append([]string{}, pkg.Imports...), pkg.TestImports...), pkg.XTestImports...)
		for _, imp := range imports {
			first := strings.Split(imp, "/")[0]
			ok := !strings.Contains(first, ".") || strings.HasPrefix(imp, "github.com/zond/godip") ||
				strings.HasPrefix(imp, "greatpowers/core")
			if !ok || strings.HasPrefix(imp, "dipbots") {
				t.Errorf("%s imports %s", p, imp)
			}
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
}

// legalPaths returns the option paths of nat in s as joined strings.
func legalPaths(s *state.State, nat godip.Nation) map[string]bool {
	res := map[string]bool{}
	for _, p := range bot.OptionPaths(s.Phase().Options(s, nat)) {
		res[strings.Join(p, " ")] = true
	}
	return res
}

// checkOrders checks that every token list is a legal path, parses, validates for nat and
// that no province gets two orders.
func checkOrders(t *testing.T, v common.Variant, s *state.State, nat godip.Nation, tokens [][]string) []godip.Adjudicator {
	t.Helper()
	legal := legalPaths(s, nat)
	bases := map[godip.Province]bool{}
	var res []godip.Adjudicator
	for _, tok := range tokens {
		if !legal[strings.Join(tok, " ")] {
			t.Fatalf("%s %s %s: %v is not a legal options path", v.Name, s.Phase(), nat, tok)
		}
		o, err := v.Parser.Parse(tok)
		if err != nil {
			t.Fatalf("%s %s %s: parse %v: %v", v.Name, s.Phase(), nat, tok, err)
		}
		if got, err := o.Validate(s); err != nil || got != nat {
			t.Fatalf("%s %s %s: %v validates as %v, %v", v.Name, s.Phase(), nat, tok, got, err)
		}
		src := o.Targets()[0].Super()
		if bases[src] {
			t.Fatalf("%s %s %s: two orders for %s", v.Name, s.Phase(), nat, src)
		}
		bases[src] = true
		res = append(res, o)
	}
	return res
}

// TestHardLegalAllVariants: on every registered variant, a game where all nations play the
// hard bot outside Movement and one nation per Movement phase (in turn) plays it there (the
// others play normal, to keep the test short): every hard order is a legal options path,
// one per unit in Movement.
func TestHardLegalAllVariants(t *testing.T) {
	for _, e := range variants.All() {
		v := e.Variant
		hard := Hard(v)
		normal := heuristic.Normal(v.Parser)
		s, err := v.Start()
		if err != nil {
			t.Fatal(err)
		}
		nats := variantNations(v)
		seen := map[godip.PhaseType]int{}
		searched := 0
		phases := 12
		if testing.Short() {
			phases = 6
		}
		for i := 0; i < phases; i++ {
			typ := s.Phase().Type()
			seen[typ]++
			all := map[godip.Province]godip.Adjudicator{}
			for k, nat := range nats {
				var tokens [][]string
				if typ != godip.Movement || k == i%len(nats) {
					tokens = hard.Tokens(s, nat, rngFor(s, nat, 1))
					if typ == godip.Movement {
						own := 0
						for _, u := range s.Units() {
							if u.Nation == nat {
								own++
							}
						}
						if len(tokens) != own {
							t.Fatalf("%s %s %s: %d orders for %d units", e.ID, s.Phase(), nat, len(tokens), own)
						}
						searched++
					}
				} else {
					tokens = normal.Tokens(s, nat, rngFor(s, nat, 1))
				}
				for _, o := range checkOrders(t, v, s, nat, tokens) {
					all[o.Targets()[0]] = o
				}
			}
			s.SetOrders(all)
			if err := s.Next(); err != nil {
				t.Fatalf("%s: %v", e.ID, err)
			}
		}
		t.Logf("%s: phases %v, %d searched decisions", e.ID, seen, searched)
	}
}

// TestHardDeterministic: the same position and seed give the same orders.
func TestHardDeterministic(t *testing.T) {
	v := classical.ClassicalVariant
	hard := Hard(v)
	normal := heuristic.Normal(v.Parser)
	s, _ := v.Start()
	for i := 0; i < 8; i++ {
		all := map[godip.Province]godip.Adjudicator{}
		for _, nat := range variantNations(v) {
			if s.Phase().Type() == godip.Movement && i%2 == 0 {
				first := hard.Tokens(s, nat, rngFor(s, nat, 3))
				if again := hard.Tokens(s, nat, rngFor(s, nat, 3)); !reflect.DeepEqual(first, again) {
					t.Fatalf("%s %s: %v then %v", s.Phase(), nat, first, again)
				}
			}
			for _, o := range normal.Orders(s, nat, rngFor(s, nat, 3)) {
				all[o.Targets()[0]] = o
			}
		}
		s.SetOrders(all)
		if err := s.Next(); err != nil {
			t.Fatal(err)
		}
	}
}

func dump(s *state.State) string {
	units, scs, dis, dislodgers, bounces, _ := s.Dump()
	return fmt.Sprint(s.Phase(), units, scs, dis, dislodgers, bounces)
}

// TestCopyStateMatchesBlank: the rollout copy (shared graph, classical backup rule, no
// neutral orders) adjudicates exactly like a copy into the variant's own Blank state, on every
// registered variant and phase type.
func TestCopyStateMatchesBlank(t *testing.T) {
	for _, e := range variants.All() {
		v := e.Variant
		fast, slow := &Search{}, &Search{Blank: v.Blank}
		normal := heuristic.Normal(v.Parser)
		s, err := v.Start()
		if err != nil {
			t.Fatal(err)
		}
		for i := 0; i < 15; i++ {
			all := map[godip.Province]godip.Adjudicator{}
			for _, nat := range variantNations(v) {
				for _, o := range normal.Orders(s, nat, rngFor(s, nat, 5)) {
					all[o.Targets()[0]] = o
				}
			}
			a, b := fast.copyState(s), slow.copyState(s)
			if dump(a) != dump(b) || !reflect.DeepEqual(a.Flags(), b.Flags()) {
				t.Fatalf("%s %s: copies differ", e.ID, s.Phase())
			}
			for _, c := range []*state.State{a, b, s} {
				c.SetOrders(all)
				if err := c.Next(); err != nil {
					t.Fatalf("%s: %v", e.ID, err)
				}
			}
			if dump(a) != dump(s) || dump(b) != dump(s) {
				t.Fatalf("%s %s: copies resolve differently:\nfast %s\nblank %s\ngame %s", e.ID, s.Phase(), dump(a), dump(b), dump(s))
			}
		}
	}
}

// Fuller boards get proportionally fewer candidate x sample rollouts, never below 3 x 2.
func TestBudgetScalesWithBoard(t *testing.T) {
	h := Hard(classical.ClassicalVariant)
	for units, want := range map[int][2]int{22: {10, 6}, 34: {10, 6}, 50: {6, 4}, 68: {5, 3}, 136: {3, 2}, 1000: {3, 2}} {
		if c, s := h.budget(units); c != want[0] || s != want[1] {
			t.Fatalf("budget(%d) = %d x %d, want %d x %d", units, c, s, want[0], want[1])
		}
	}
}

// The candidate generator draws several distinct legal order sets in one position.
func TestHardDrawsDistinctCandidates(t *testing.T) {
	v := classical.ClassicalVariant
	s, _ := v.Start()
	d := NewDecision(s)
	h := Hard(v)
	for _, nat := range variantNations(v) {
		rng := rngFor(s, nat, 7)
		keys := map[string]bool{}
		for i := 0; i < h.Candidates; i++ {
			c := h.Gen.Draw(d, nat, child(rng))
			checkOrders(t, v, s, nat, c)
			keys[tokensKey(c)] = true
		}
		t.Logf("%s: %d distinct of %d draws", nat, len(keys), h.Candidates)
		if len(keys) < 2 {
			t.Fatalf("%s: the generator drew one order set %d times", nat, h.Candidates)
		}
	}
}
