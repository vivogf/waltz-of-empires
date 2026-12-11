package game

import (
	"reflect"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/classical"
)

func TestNormalizeOptionsUnwrapsFilterAndMovesSrcFirst(t *testing.T) {
	build := func(v godip.OptionValue) godip.FilteredOptionValue {
		return godip.FilteredOptionValue{Filter: "MAX:Build:1", Value: v}
	}
	opts := godip.Options{
		godip.Province("stp/nc"): godip.Options{
			godip.OrderType("Build"): godip.Options{
				build(godip.UnitType("Army")):  godip.Options{godip.SrcProvince("stp"): nil},
				build(godip.UnitType("Fleet")): godip.Options{godip.SrcProvince("stp/nc"): nil},
			},
		},
		godip.Province("lon"): godip.Options{
			godip.OrderType("Move"): godip.Options{
				godip.SrcProvince("lon"): godip.Options{godip.Province("nth"): nil, godip.Province("eng"): nil},
			},
			godip.OrderType("Disband"): godip.Options{
				godip.FilteredOptionValue{Filter: "MAX:Disband:0", Value: godip.SrcProvince("lon")}: nil,
			},
		},
	}
	got := NormalizeOptions(opts)
	want := OrderTree{
		"stp":    {"Build": {"Army": {}}},
		"stp/nc": {"Build": {"Fleet": {}}},
		"lon":    {"Move": {"nth": {}, "eng": {}}, "Disband": {}},
	}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("got %v\nwant %v", got, want)
	}
	if !got.Has([]string{"lon", "Disband"}) || got.Has([]string{"lon", "Move"}) || got.Has([]string{"lon", "Move", "nth", "x"}) {
		t.Fatal("Has does not match leaves exactly")
	}
	if p := got.Paths(); len(p) != 5 || !reflect.DeepEqual(p[0], []string{"lon", "Disband"}) {
		t.Fatalf("paths %v", p)
	}
}

func TestOrderTokensRoundTrip(t *testing.T) {
	for _, tokens := range [][]string{
		{"lon", "Hold"}, {"lon", "Move", "nth"}, {"lon", "MoveViaConvoy", "bel"},
		{"lon", "Support", "wal", "wal"}, {"lon", "Support", "lvp", "wal"},
		{"nth", "Convoy", "lon", "bel"}, {"stp/nc", "Build", "Fleet"}, {"lon", "Disband"},
	} {
		o, err := classical.Parser.Parse(tokens)
		if err != nil {
			t.Fatal(err)
		}
		if got := OrderTokens(o); !reflect.DeepEqual(got, tokens) {
			t.Fatalf("%v → %v", tokens, got)
		}
	}
}

func TestDecisionSeedDependsOnEveryPart(t *testing.T) {
	ph := classical.NewPhase(1901, godip.Spring, godip.Movement)
	a := DecisionSeed(1, ph, "England", "random")
	if a != DecisionSeed(1, ph, "England", "random") {
		t.Fatal("not stable")
	}
	for _, b := range []int64{
		DecisionSeed(2, ph, "England", "random"),
		DecisionSeed(1, classical.NewPhase(1902, godip.Spring, godip.Movement), "England", "random"),
		DecisionSeed(1, classical.NewPhase(1901, godip.Fall, godip.Movement), "England", "random"),
		DecisionSeed(1, classical.NewPhase(1901, godip.Spring, godip.Retreat), "England", "random"),
		DecisionSeed(1, ph, "France", "random"),
		DecisionSeed(1, ph, "England", "hard"),
	} {
		if b == a {
			t.Fatal("seed ignores a part")
		}
	}
}
