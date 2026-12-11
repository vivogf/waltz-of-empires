package game

import (
	"crypto/sha256"
	"math/rand"
	"reflect"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/classical"

	"greatpowers/core/bot/heuristic"
	"greatpowers/core/bot/random"
	"greatpowers/core/bot/search"
	"greatpowers/core/variants"
)

// VAL-BOT-008 (a): random selects the random bot; easy and normal select the heuristic
// product bot; hard selects the search bot.
func TestBotForLevels(t *testing.T) {
	v := classical.ClassicalVariant
	if _, ok := BotFor(LevelRandom, v).(random.Random); !ok {
		t.Fatalf("random -> %T", BotFor(LevelRandom, v))
	}
	for level, want := range map[string]string{LevelEasy: "easy", LevelNormal: "normal"} {
		b, ok := BotFor(level, v).(heuristic.Bot)
		if !ok {
			t.Fatalf("%s -> %T, want heuristic.Bot", level, BotFor(level, v))
		}
		if b.Name() != want {
			t.Fatalf("%s -> %s, want %s", level, b.Name(), want)
		}
	}
	if b, ok := BotFor(LevelHard, v).(*search.Search); !ok || b.Name() != "hard" {
		t.Fatalf("hard -> %T %v, want *search.Search named hard", BotFor(LevelHard, v), BotFor(LevelHard, v).Name())
	}
}

func historyOf(t *testing.T, seed int64, level string, until int) []PhaseSummary {
	t.Helper()
	e, _ := variants.Get("classical")
	g, err := New("t", e, Config{Variant: "classical", Seed: seed, BotLevel: level})
	if err != nil {
		t.Fatal(err)
	}
	for !g.Finished && g.State.Phase().Year() <= until {
		if _, err := g.Advance(); err != nil {
			t.Fatal(err)
		}
	}
	return g.History
}

// VAL-BOT-013: easy = heuristic + noise. (a) In the positions of 5 normal games to 1905,
// the easy bot orders differently from the normal bot in at least one Movement decision;
// (b) easy games with seeds 1 and 2 differ.
func TestEasyAddsNoiseToHeuristic(t *testing.T) {
	e, _ := variants.Get("classical")
	parser := e.Variant.Parser
	decisions, differ, normalDiffer := 0, 0, 0
	for seed := int64(1); seed <= 5; seed++ {
		g, err := New("t", e, Config{Variant: "classical", Seed: seed, BotLevel: LevelNormal})
		if err != nil {
			t.Fatal(err)
		}
		for !g.Finished && g.State.Phase().Year() <= 1905 {
			s := g.State
			ph := s.Phase()
			if ph.Type() == godip.Movement {
				for _, nat := range e.SortedNations() {
					normal := heuristic.Normal(parser).Tokens(s, nat, rand.New(rand.NewSource(DecisionSeed(seed, ph, nat, LevelNormal))))
					easy := heuristic.Easy(parser).Tokens(s, nat, rand.New(rand.NewSource(DecisionSeed(seed, ph, nat, LevelEasy))))
					other := heuristic.Normal(parser).Tokens(s, nat, rand.New(rand.NewSource(DecisionSeed(seed+1000, ph, nat, LevelNormal))))
					decisions++
					if !reflect.DeepEqual(normal, easy) {
						differ++
					}
					if !reflect.DeepEqual(normal, other) {
						normalDiffer++
					}
				}
			}
			if _, err := g.Advance(); err != nil {
				t.Fatal(err)
			}
		}
	}
	t.Logf("easy differs from normal in %d of %d Movement decisions", differ, decisions)
	t.Logf("normal with another decision seed differs in %d of %d Movement decisions", normalDiffer, decisions)
	if differ == 0 {
		t.Fatal("easy never differs from normal")
	}
	a, b := historyOf(t, 1, LevelEasy, 1905), historyOf(t, 2, LevelEasy, 1905)
	diffPhases := 0
	for i := range min(len(a), len(b)) {
		if !reflect.DeepEqual(a[i], b[i]) {
			diffPhases++
		}
	}
	t.Logf("easy seed 1 vs seed 2: %d of %d phases differ", diffPhases, min(len(a), len(b)))
	if diffPhases == 0 && len(a) == len(b) {
		t.Fatal("easy games with seeds 1 and 2 are identical")
	}
}

type detailCase struct {
	name    string
	units   map[godip.Province]godip.Unit
	pending map[godip.Nation][][]string
	want    map[string]string // source -> expected detail ("" = not checked)
}

func A(n godip.Nation) godip.Unit { return godip.Unit{Type: godip.Army, Nation: n} }
func F(n godip.Nation) godip.Unit { return godip.Unit{Type: godip.Fleet, Nation: n} }

var detailCases = []detailCase{
	{"three-way bounce", map[godip.Province]godip.Unit{"bur": A(godip.France), "boh": A(godip.Austria), "tyr": A(godip.Italy)},
		map[godip.Nation][][]string{godip.France: {{"bur", "Move", "mun"}}, godip.Austria: {{"boh", "Move", "mun"}}, godip.Italy: {{"tyr", "Move", "mun"}}},
		map[string]string{"boh": "ErrBounce:bur", "bur": "ErrBounce:boh", "tyr": "ErrBounce:boh"}},
	{"support cut by three", map[godip.Province]godip.Unit{"mun": A(godip.Germany), "ber": A(godip.Germany), "bur": A(godip.France), "boh": A(godip.Austria), "tyr": A(godip.Italy)},
		map[godip.Nation][][]string{godip.Germany: {{"mun", "Support", "ber", "ber"}, {"ber", "Hold"}},
			godip.France: {{"bur", "Move", "mun"}}, godip.Austria: {{"boh", "Move", "mun"}}, godip.Italy: {{"tyr", "Move", "mun"}}},
		map[string]string{"mun": "ErrSupportBroken:boh"}},
	// The holder's own support (kie) counts in godip's first competition pass but not in the
	// second one, where boh and sil both match.
	{"holder supports the attacker", map[godip.Province]godip.Unit{"bur": A(godip.France), "ruh": A(godip.France), "mun": A(godip.Germany), "kie": A(godip.Germany),
		"boh": A(godip.Austria), "tyr": A(godip.Austria), "sil": A(godip.Russia), "ber": A(godip.Russia)},
		map[godip.Nation][][]string{godip.France: {{"bur", "Move", "mun"}, {"ruh", "Support", "bur", "mun"}},
			godip.Germany: {{"mun", "Hold"}, {"kie", "Support", "bur", "mun"}},
			godip.Austria: {{"boh", "Move", "mun"}, {"tyr", "Support", "boh", "mun"}},
			godip.Russia:  {{"sil", "Move", "mun"}, {"ber", "Support", "sil", "mun"}}},
		map[string]string{"bur": "ErrBounce:boh", "boh": "ErrBounce:bur", "sil": "ErrBounce:boh"}},
	{"holder's nation supports a competitor", map[godip.Province]godip.Unit{"bur": A(godip.France), "par": A(godip.France), "mun": A(godip.Germany), "ruh": A(godip.Germany),
		"pic": A(godip.England), "bel": A(godip.England), "gas": A(godip.Austria), "mar": A(godip.Austria)},
		map[godip.Nation][][]string{godip.France: {{"bur", "Hold"}, {"par", "Support", "mun", "bur"}},
			godip.Germany: {{"mun", "Move", "bur"}, {"ruh", "Support", "mun", "bur"}},
			godip.England: {{"pic", "Move", "bur"}, {"bel", "Support", "pic", "bur"}},
			godip.Austria: {{"gas", "Move", "bur"}, {"mar", "Support", "gas", "bur"}}},
		map[string]string{"mun": "ErrBounce:gas", "pic": "ErrBounce:gas", "gas": "ErrBounce:mun"}},
	// A convoyed army without a convoy is no competitor.
	{"failed convoy lon", map[godip.Province]godip.Unit{"lon": A(godip.England), "nth": F(godip.England), "pic": A(godip.France), "hol": A(godip.Germany)},
		map[godip.Nation][][]string{godip.England: {{"lon", "Move", "bel"}, {"nth", "Hold"}}, godip.France: {{"pic", "Move", "bel"}}, godip.Germany: {{"hol", "Move", "bel"}}},
		map[string]string{"hol": "ErrBounce:pic", "pic": "ErrBounce:hol"}},
	{"failed convoy edi", map[godip.Province]godip.Unit{"edi": A(godip.England), "nth": F(godip.England), "pic": A(godip.France), "ruh": A(godip.Germany)},
		map[godip.Nation][][]string{godip.England: {{"edi", "Move", "bel"}, {"nth", "Hold"}}, godip.France: {{"pic", "Move", "bel"}}, godip.Germany: {{"ruh", "Move", "bel"}}},
		map[string]string{"pic": "ErrBounce:ruh", "ruh": "ErrBounce:pic"}},
	// The convoyed edi breaker has no convoy path that avoids nwy's support target (nth), so
	// godip's convoy carve-out does not count it.
	{"c1 convoy carve-out cut", map[godip.Province]godip.Unit{"nwy": F(godip.Russia), "ska": F(godip.Russia), "nth": F(godip.England), "edi": A(godip.England), "swe": A(godip.Germany)},
		map[godip.Nation][][]string{godip.Russia: {{"nwy", "Support", "ska", "nth"}, {"ska", "Move", "nth"}},
			godip.England: {{"nth", "Convoy", "edi", "nwy"}, {"edi", "Move", "nwy"}}, godip.Germany: {{"swe", "Move", "nwy"}}},
		map[string]string{"nwy": "ErrSupportBroken:swe"}},
	// bre moves via convoy with only a foreign convoy order and no verified path: godip treats
	// it as a land move dislodged head to head by pic, so it is no competitor for bel.
	{"c2 foreign convoy via, h2h", map[godip.Province]godip.Unit{"bre": A(godip.France), "mid": F(godip.England), "eng": F(godip.Italy), "pic": A(godip.Germany),
		"gas": A(godip.Germany), "bel": A(godip.Austria), "par": A(godip.Russia)},
		map[godip.Nation][][]string{godip.France: {{"bre", "MoveViaConvoy", "pic"}}, godip.England: {{"mid", "Convoy", "bre", "pic"}}, godip.Italy: {{"eng", "Hold"}},
			godip.Germany: {{"pic", "Move", "bre"}, {"gas", "Support", "pic", "bre"}}, godip.Austria: {{"bel", "Move", "pic"}}, godip.Russia: {{"par", "Move", "pic"}}},
		map[string]string{"bel": "ErrBounce:par"}},
	{"c7 convoy paradox", map[godip.Province]godip.Unit{"lon": F(godip.England), "wal": F(godip.England), "bre": A(godip.France), "eng": F(godip.France),
		"nth": F(godip.Germany), "yor": A(godip.Russia)},
		map[godip.Nation][][]string{godip.England: {{"lon", "Support", "wal", "eng"}, {"wal", "Move", "eng"}},
			godip.France: {{"bre", "Move", "lon"}, {"eng", "Convoy", "bre", "lon"}}, godip.Germany: {{"nth", "Move", "lon"}}, godip.Russia: {{"yor", "Move", "lon"}}},
		map[string]string{"lon": "ErrSupportBroken:nth"}},
	// mun is dislodged head to head by bur (supported by ruh), so it is no competitor for bur.
	{"head to head", map[godip.Province]godip.Unit{"bur": A(godip.France), "ruh": A(godip.France), "mun": A(godip.Germany), "pic": A(godip.England), "par": A(godip.Italy)},
		map[godip.Nation][][]string{godip.France: {{"bur", "Move", "mun"}, {"ruh", "Support", "bur", "mun"}},
			godip.Germany: {{"mun", "Move", "bur"}}, godip.England: {{"pic", "Move", "bur"}}, godip.Italy: {{"par", "Move", "bur"}}},
		map[string]string{"par": "ErrBounce:pic", "pic": "ErrBounce:par"}},
}

// Bounce and cut-support details name the smallest source among the moves godip could have
// named (godip alone picks one in map order, which made saved histories differ between runs
// of the same seed). Each position runs 150 times in one process: one detail per order and
// one Save hash.
func TestBounceDetailDeterministic(t *testing.T) {
	e, _ := variants.Get("classical")
	for _, c := range detailCases {
		details := map[string]map[string]bool{}
		hashes := map[[32]byte]bool{}
		for run := 0; run < 150; run++ {
			g, err := New("t", e, Config{Variant: "classical", Seed: 1})
			if err != nil {
				t.Fatal(err)
			}
			s := classical.Blank(classical.NewPhase(1901, godip.Spring, godip.Movement))
			if err := s.SetUnits(c.units); err != nil {
				t.Fatal(err)
			}
			s.SetSupplyCenters(map[godip.Province]godip.Nation{"par": godip.France, "vie": godip.Austria, "rom": godip.Italy})
			g.State = s
			g.Pending = c.pending
			if _, err := g.Advance(); err != nil {
				t.Fatal(err)
			}
			for _, o := range g.History[0].Orders {
				if details[o.Order[0]] == nil {
					details[o.Order[0]] = map[string]bool{}
				}
				details[o.Order[0]][o.Result+" "+o.Detail] = true
				if w := c.want[o.Order[0]]; w != "" && o.Detail != w {
					t.Fatalf("%s run %d: %v, want %s", c.name, run, o, w)
				}
			}
			raw, err := Canonical(g.Save())
			if err != nil {
				t.Fatal(err)
			}
			hashes[sha256.Sum256([]byte(raw))] = true
		}
		for src, d := range details {
			if len(d) != 1 {
				t.Fatalf("%s: %s has %d different results/details: %v", c.name, src, len(d), d)
			}
		}
		if len(hashes) != 1 {
			t.Fatalf("%s: %d different saves", c.name, len(hashes))
		}
		t.Logf("%s: %v", c.name, details)
	}
}

// Same seed, same level: the whole game repeats exactly.
func TestProductLevelsDeterministic(t *testing.T) {
	for _, level := range []string{LevelEasy, LevelNormal, LevelHard} {
		a, b := historyOf(t, 11, level, 1905), historyOf(t, 11, level, 1905)
		for i := range min(len(a), len(b)) {
			if !reflect.DeepEqual(a[i], b[i]) {
				t.Fatalf("%s: two games with seed 11 differ in %v:\n%v\n%v", level, a[i].Phase, a[i].Orders, b[i].Orders)
			}
		}
		if len(a) != len(b) {
			t.Fatalf("%s: %d vs %d phases", level, len(a), len(b))
		}
	}
}
