package heuristic

import (
	"fmt"
	"hash/fnv"
	"math"
	"math/rand"
	"reflect"
	"sort"
	"strings"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/state"
	"github.com/zond/godip/variants/ancientmediterranean"
	"github.com/zond/godip/variants/chaos"
	"github.com/zond/godip/variants/classical"
	"github.com/zond/godip/variants/coldwar"
	"github.com/zond/godip/variants/common"
	"github.com/zond/godip/variants/franceaustria"
	"github.com/zond/godip/variants/hundred"
	"github.com/zond/godip/variants/italygermany"
	"github.com/zond/godip/variants/northseawars"
	"github.com/zond/godip/variants/pure"
	"github.com/zond/godip/variants/twentytwenty"

	"greatpowers/core/bot"
)

func seedOf(parts ...any) int64 {
	h := fnv.New64a()
	fmt.Fprint(h, parts...)
	return int64(h.Sum64())
}

func rngFor(s *state.State, nat godip.Nation, level string, game int64) *rand.Rand {
	ph := s.Phase()
	return rand.New(rand.NewSource(seedOf(game, "|", ph.Year(), "|", ph.Season(), "|", ph.Type(), "|", nat, "|", level)))
}

func sortedNations(v common.Variant) []godip.Nation {
	ns := append([]godip.Nation(nil), v.Nations...)
	sort.Slice(ns, func(i, j int) bool { return ns[i] < ns[j] })
	return ns
}

// checkPhase asks the bot of every nation for orders, checks that each order is legal and
// returns the orders keyed by source province.
func checkPhase(t *testing.T, v common.Variant, s *state.State, b Bot, game int64) map[godip.Province]godip.Adjudicator {
	t.Helper()
	all := map[godip.Province]godip.Adjudicator{}
	typ := s.Phase().Type()
	for _, nat := range sortedNations(v) {
		legal := map[string]bool{}
		for _, p := range bot.OptionPaths(s.Phase().Options(s, nat)) {
			legal[strings.Join(p, " ")] = true
		}
		tokens := b.Tokens(s, nat, rngFor(s, nat, b.Level, game))
		balance := 0
		if typ == godip.Adjustment {
			balance = bot.AdjustmentBalance(s, nat)
		}
		bases := map[godip.Province]bool{}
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
			src := o.Targets()[0]
			if bases[src.Super()] {
				t.Fatalf("%s %s %s: two orders for %s", v.Name, s.Phase(), nat, src.Super())
			}
			bases[src.Super()] = true
			all[src] = o
		}
		switch {
		case typ == godip.Movement:
			own := 0
			for _, u := range s.Units() {
				if u.Nation == nat {
					own++
				}
			}
			if len(tokens) != own {
				t.Fatalf("%s %s %s: %d orders for %d units", v.Name, s.Phase(), nat, len(tokens), own)
			}
		case typ == godip.Retreat:
			own := 0
			for _, u := range s.Dislodgeds() {
				if u.Nation == nat {
					own++
				}
			}
			if len(tokens) != own {
				t.Fatalf("%s %s %s: %d orders for %d dislodged units", v.Name, s.Phase(), nat, len(tokens), own)
			}
		case balance < 0:
			if len(tokens) != -balance {
				t.Fatalf("%s %s %s: %d disbands, balance %d", v.Name, s.Phase(), nat, len(tokens), balance)
			}
		case balance > 0:
			free := map[godip.Province]bool{}
			for _, p := range bot.OptionPaths(s.Phase().Options(s, nat)) {
				free[godip.Province(p[0]).Super()] = true
			}
			want := min(balance, len(free))
			if len(tokens) != want {
				t.Fatalf("%s %s %s: %d builds, want %d (balance %d)", v.Name, s.Phase(), nat, len(tokens), want, balance)
			}
		}
	}
	return all
}

var legalVariants = []common.Variant{
	classical.ClassicalVariant, pure.PureVariant, coldwar.ColdWarVariant, hundred.HundredVariant,
	ancientmediterranean.AncientMediterraneanVariant, northseawars.NorthSeaWarsVariant,
	franceaustria.FranceAustriaVariant, italygermany.ItalyGermanyVariant,
	chaos.ChaosVariant, twentytwenty.TwentyTwentyVariant,
}

// TestOrdersLegalAllVariants plays bot-only games on every importable shipped-style
// variant (incl. build-anywhere, any-home-centre and start-with-builds) with both levels
// and checks every order of every phase type.
func TestOrdersLegalAllVariants(t *testing.T) {
	for _, v := range legalVariants {
		for _, b := range []Bot{Easy(v.Parser), Normal(v.Parser)} {
			for game := int64(1); game <= 2; game++ {
				phases := 30
				if len(v.Nations) > 10 {
					// Chaos (34 nations) and Twenty Twenty are only here for their build
					// rules; a short game covers them.
					if game > 1 {
						break
					}
					phases = 11
				}
				if testing.Short() {
					phases = 8
				}
				s, err := v.Start()
				if err != nil {
					t.Fatal(err)
				}
				seen := map[godip.PhaseType]int{}
				for i := 0; i < phases; i++ {
					seen[s.Phase().Type()]++
					s.SetOrders(checkPhase(t, v, s, b, game))
					if err := s.Next(); err != nil {
						t.Fatalf("%s: %v", v.Name, err)
					}
					if v.SoloWinner != nil && v.SoloWinner(s) != "" {
						break
					}
				}
				if !testing.Short() && (seen[godip.Movement] == 0 || seen[godip.Adjustment] == 0) {
					t.Fatalf("%s %s game %d: phase types %v", v.Name, b.Level, game, seen)
				}
				t.Logf("%s %s game %d: phases %v", v.Name, b.Level, game, seen)
			}
		}
	}
}

// The architecture-independent helpers stay close to the math package.
func TestArithHelpers(t *testing.T) {
	for d := 0; d <= maxDist; d++ {
		if got, want := halfPow(d), math.Pow(0.5, float64(d)/2); math.Abs(got-want) > 1e-15 {
			t.Fatalf("halfPow(%d) = %v, want %v", d, got, want)
		}
	}
	for x := -40.0; x <= 40; x += 0.37 {
		if got, want := exp(x), math.Exp(x); math.Abs(got-want) > 1e-12*want {
			t.Fatalf("exp(%v) = %v, want %v", x, got, want)
		}
	}
	rng := rand.New(rand.NewSource(1))
	sum, sq := 0.0, 0.0
	const n = 200000
	for i := 0; i < n; i++ {
		x := normal(rng)
		sum += x
		sq += x * x
	}
	if mean, v := sum/n, sq/n-(sum/n)*(sum/n); math.Abs(mean) > 0.01 || math.Abs(v-1) > 0.01 {
		t.Fatalf("normal: mean %v variance %v", mean, v)
	}
}

// TestDeterministic: the same state and seed give the same orders, for both levels and
// every phase type of a classical game.
func TestDeterministic(t *testing.T) {
	v := classical.ClassicalVariant
	s, _ := v.Start()
	for i := 0; i < 25; i++ {
		for _, b := range []Bot{Easy(v.Parser), Normal(v.Parser)} {
			for _, nat := range sortedNations(v) {
				first := b.Tokens(s, nat, rngFor(s, nat, b.Level, 9))
				for k := 0; k < 3; k++ {
					if again := b.Tokens(s, nat, rngFor(s, nat, b.Level, 9)); !reflect.DeepEqual(first, again) {
						t.Fatalf("%s %s %s: %v then %v", b.Level, s.Phase(), nat, first, again)
					}
				}
			}
		}
		s.SetOrders(checkPhase(t, v, s, Normal(v.Parser), 9))
		if err := s.Next(); err != nil {
			t.Fatal(err)
		}
	}
}

// scripted builds a classical position from unit and SC lists.
func scripted(t *testing.T, season godip.Season, units map[godip.Province]godip.Unit, scs map[godip.Province]godip.Nation) *state.State {
	t.Helper()
	s := classical.Blank(classical.NewPhase(1901, season, godip.Movement))
	if err := s.SetUnits(units); err != nil {
		t.Fatal(err)
	}
	s.SetSupplyCenters(scs)
	return s
}

// TestConvoyToContinent: England with an army in London and a fleet in the North Sea, all
// continental centres neutral. Walking over land gains nothing; the bot ships the army to the
// continent with a convoy through the North Sea.
func TestConvoyToContinent(t *testing.T) {
	v := classical.ClassicalVariant
	s := scripted(t, godip.Fall, map[godip.Province]godip.Unit{
		"lon": {Type: godip.Army, Nation: godip.England},
		"nth": {Type: godip.Fleet, Nation: godip.England},
	}, map[godip.Province]godip.Nation{"lon": godip.England, "edi": godip.England, "lvp": godip.England})
	for seed := int64(1); seed <= 5; seed++ {
		got := Normal(v.Parser).Tokens(s, godip.England, rand.New(rand.NewSource(seed)))
		var move, convoy []string
		for _, tok := range got {
			switch tok[0] {
			case "lon":
				move = tok
			case "nth":
				convoy = tok
			}
		}
		if len(move) != 3 || move[1] != "Move" || len(convoy) != 4 || convoy[1] != "Convoy" ||
			convoy[2] != "lon" || convoy[3] != move[2] {
			t.Fatalf("seed %d: want A lon convoyed by F nth, got %v", seed, got)
		}
		t.Logf("seed %d: %v", seed, got)
		// The convoy actually succeeds.
		s2 := scripted(t, godip.Fall, map[godip.Province]godip.Unit{
			"lon": {Type: godip.Army, Nation: godip.England},
			"nth": {Type: godip.Fleet, Nation: godip.England},
		}, map[godip.Province]godip.Nation{"lon": godip.England, "edi": godip.England, "lvp": godip.England})
		ords := map[godip.Province]godip.Adjudicator{}
		for _, o := range Normal(v.Parser).Orders(s2, godip.England, rand.New(rand.NewSource(seed))) {
			ords[o.Targets()[0]] = o
		}
		s2.SetOrders(ords)
		if err := s2.Next(); err != nil {
			t.Fatal(err)
		}
		if _, _, ok := s2.Unit(godip.Province(move[2])); !ok {
			t.Fatalf("seed %d: army did not arrive in %s", seed, move[2])
		}
	}
}

// TestSupportsAttackOnHeldCentre: a German army holds German Belgium; France has two armies
// next to it and no free centre elsewhere in reach. One army alone would bounce, so the bot
// attacks with support.
func TestSupportsAttackOnHeldCentre(t *testing.T) {
	v := classical.ClassicalVariant
	s := scripted(t, godip.Fall, map[godip.Province]godip.Unit{
		"bur": {Type: godip.Army, Nation: godip.France},
		"pic": {Type: godip.Army, Nation: godip.France},
		"bel": {Type: godip.Army, Nation: godip.Germany},
	}, map[godip.Province]godip.Nation{"bel": godip.Germany, "hol": godip.Germany, "par": godip.France, "bre": godip.France,
		"mar": godip.France, "mun": godip.France})
	got := Normal(v.Parser).Tokens(s, godip.France, rand.New(rand.NewSource(1)))
	joined := map[string]bool{}
	for _, tok := range got {
		joined[strings.Join(tok, " ")] = true
	}
	ok := (joined["bur Move bel"] && joined["pic Support bur bel"]) || (joined["pic Move bel"] && joined["bur Support pic bel"])
	if !ok {
		t.Fatalf("want a supported attack on bel, got %v", got)
	}
}

// TestBuildsAndDisbands: builds go to free home centres up to the balance; with too many
// units the bot disbands exactly the excess.
func TestBuildsAndDisbands(t *testing.T) {
	v := classical.ClassicalVariant
	s := classical.Blank(classical.NewPhase(1901, godip.Fall, godip.Adjustment))
	if err := s.SetUnits(map[godip.Province]godip.Unit{"lon": {Type: godip.Fleet, Nation: godip.England}}); err != nil {
		t.Fatal(err)
	}
	s.SetSupplyCenters(map[godip.Province]godip.Nation{"lon": godip.England, "edi": godip.England, "lvp": godip.England, "nwy": godip.England})
	got := Normal(v.Parser).Tokens(s, godip.England, rand.New(rand.NewSource(1)))
	if len(got) != 2 {
		t.Fatalf("builds %v, want 2 (edi, lvp)", got)
	}
	for _, tok := range got {
		if tok[1] != "Build" || (tok[0] != "edi" && tok[0] != "lvp") {
			t.Fatalf("build %v", tok)
		}
	}
	s = classical.Blank(classical.NewPhase(1901, godip.Fall, godip.Adjustment))
	if err := s.SetUnits(map[godip.Province]godip.Unit{
		"lon": {Type: godip.Fleet, Nation: godip.England}, "edi": {Type: godip.Fleet, Nation: godip.England},
		"lvp": {Type: godip.Army, Nation: godip.England}, "wal": {Type: godip.Army, Nation: godip.England},
	}); err != nil {
		t.Fatal(err)
	}
	s.SetSupplyCenters(map[godip.Province]godip.Nation{"lon": godip.England, "edi": godip.England})
	got = Normal(v.Parser).Tokens(s, godip.England, rand.New(rand.NewSource(1)))
	if len(got) != 2 || got[0][1] != "Disband" || got[1][1] != "Disband" {
		t.Fatalf("disbands %v, want 2", got)
	}
}

// TestRetreatsToDistinctProvinces: two dislodged units of one nation never retreat to the
// same province.
func TestRetreatsToDistinctProvinces(t *testing.T) {
	v := classical.ClassicalVariant
	s := classical.Blank(classical.NewPhase(1901, godip.Spring, godip.Retreat))
	if err := s.SetUnits(map[godip.Province]godip.Unit{
		"bur": {Type: godip.Army, Nation: godip.Germany}, "pic": {Type: godip.Army, Nation: godip.Germany},
	}); err != nil {
		t.Fatal(err)
	}
	s.SetDislodged("bur", godip.Unit{Type: godip.Army, Nation: godip.France})
	s.SetDislodged("pic", godip.Unit{Type: godip.Army, Nation: godip.France})
	s.SetDislodger("mun", "bur")
	s.SetDislodger("bel", "pic")
	for seed := int64(1); seed <= 20; seed++ {
		got := Easy(v.Parser).Tokens(s, godip.France, rand.New(rand.NewSource(seed)))
		if len(got) != 2 {
			t.Fatalf("seed %d: %v", seed, got)
		}
		if got[0][1] == "Move" && got[1][1] == "Move" && got[0][2] == got[1][2] {
			t.Fatalf("seed %d: both retreat to %s", seed, got[0][2])
		}
	}
}
