package game

import (
	"reflect"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/classical"
	"github.com/zond/godip/variants/pure"

	"greatpowers/core/variants"
)

func TestCanonicalSortsKeys(t *testing.T) {
	type s struct {
		B int            `json:"b"`
		A map[string]int `json:"a"`
		C string         `json:"c"`
	}
	got, err := Canonical(s{B: 1, A: map[string]int{"z": 1, "y": 2}, C: "<&>"})
	if err != nil {
		t.Fatal(err)
	}
	if want := `{"a":{"y":2,"z":1},"b":1,"c":"<&>"}`; got != want {
		t.Fatalf("got %s, want %s", got, want)
	}
}

func TestCanonicalKeepsLargeIntegers(t *testing.T) {
	got, err := Canonical(map[string]int64{"seed": 9007199254740993})
	if err != nil {
		t.Fatal(err)
	}
	if got != `{"seed":9007199254740993}` {
		t.Fatalf("got %s", got)
	}
}

func TestProvinceKinds(t *testing.T) {
	g := classical.ClassicalVariant.Graph()
	for p, want := range map[godip.Province]string{
		"par": KindLand, "lon": KindCoastal, "stp": KindCoastal, "stp/nc": KindCoast, "nth": KindSea, "mos": KindLand,
	} {
		if got := ProvinceKind(g, p); got != want {
			t.Fatalf("%s: %s, want %s", p, got, want)
		}
	}
	if n := len(BaseProvinces(g)); n != 75 {
		t.Fatalf("%d base provinces", n)
	}
}

func TestDefaultHomeTerritoryClassical(t *testing.T) {
	g := classical.ClassicalVariant.Graph()
	ht := DefaultHomeTerritory(g)
	want := map[godip.Province]godip.Nation{
		"wal": godip.England, "yor": godip.England, "cly": godip.England,
		"pic": godip.France, "gas": godip.France,
		"ruh": godip.Germany,
		"tus": godip.Italy, "apu": godip.Italy,
		"lvn": godip.Russia, "ukr": godip.Russia, "fin": godip.Russia,
		"syr": godip.Turkey,
	}
	for p, n := range want {
		if ht[p] != n {
			t.Fatalf("%s: %q, want %q", p, ht[p], n)
		}
	}
	// Each of these is one step from home SCs of two powers (e.g. bur: par/mar and mun).
	for _, p := range []godip.Province{"boh", "gal", "tyr", "bur", "pru", "sil", "arm", "pie"} {
		if n, ok := ht[p]; ok {
			t.Fatalf("%s should be a neutral tie, got %s", p, n)
		}
	}
	for p := range ht {
		if g.SC(p) != nil || ProvinceKind(g, p) == KindSea {
			t.Fatalf("%s: SC or sea in home territory", p)
		}
	}
}

func TestDefaultHomeTerritoryPureIsEmpty(t *testing.T) {
	if ht := DefaultHomeTerritory(pure.PureVariant.Graph()); len(ht) != 0 {
		t.Fatalf("pure has only SCs, got %v", ht)
	}
}

func TestApplyOccupationAndControlView(t *testing.T) {
	e, _ := variants.Get("classical")
	g, err := New("t1", e, Config{Variant: "classical", Seed: 1})
	if err != nil {
		t.Fatal(err)
	}
	graph := g.State.Graph()
	g.State.RemoveUnit("lvp")
	if err := g.State.SetUnit("wal", godip.Unit{Type: godip.Army, Nation: godip.France}); err != nil {
		t.Fatal(err)
	}
	if err := g.State.SetUnit("nth", godip.Unit{Type: godip.Fleet, Nation: godip.Germany}); err != nil {
		t.Fatal(err)
	}
	g.State.RemoveUnit("stp/sc")
	if err := g.State.SetUnit("fin", godip.Unit{Type: godip.Fleet, Nation: godip.Turkey}); err != nil {
		t.Fatal(err)
	}
	ApplyOccupation(graph, g.Control, g.State)
	cv := ControlView(graph, g.Control, g.State)
	if cv["wal"] != "France" || cv["fin"] != "Turkey" {
		t.Fatalf("occupation not applied: wal=%s fin=%s", cv["wal"], cv["fin"])
	}
	if _, ok := cv["nth"]; ok {
		t.Fatal("sea became controlled")
	}
	// SC provinces follow ownership, not occupation.
	if cv["lvp"] != "England" || cv["stp"] != "Russia" {
		t.Fatalf("SC control lvp=%s stp=%s", cv["lvp"], cv["stp"])
	}
	g.State.SetSC("lvp", godip.Germany)
	if cv := ControlView(graph, g.Control, g.State); cv["lvp"] != "Germany" {
		t.Fatalf("SC control after ownership change: %s", cv["lvp"])
	}
}

func TestNewBotLevels(t *testing.T) {
	e, _ := variants.Get("classical")
	g, err := New("t1", e, Config{Variant: "classical", Human: "England", BotLevels: map[string]string{"France": "hard", "England": "easy"}})
	if err != nil {
		t.Fatal(err)
	}
	want := map[godip.Nation]string{"Austria": "normal", "France": "hard", "Germany": "normal", "Italy": "normal", "Russia": "normal", "Turkey": "normal"}
	if !reflect.DeepEqual(g.BotLevels, want) {
		t.Fatalf("levels %v", g.BotLevels)
	}
}

func TestViewAdjustmentsOnlyInAdjustmentPhase(t *testing.T) {
	e, _ := variants.Get("classical")
	g, err := New("t1", e, Config{Variant: "classical"})
	if err != nil {
		t.Fatal(err)
	}
	if v := g.View(); len(v.Adjustments) != 0 {
		t.Fatalf("movement phase adjustments %v", v.Adjustments)
	}
	units, scs, _, _, _, _ := g.State.Dump()
	scs["bel"] = godip.France
	s := e.Variant.Blank(e.Variant.Phase(1901, godip.Fall, godip.Adjustment)).Load(units, scs,
		map[godip.Province]godip.Unit{}, map[godip.Province]godip.Province{}, map[godip.Province]map[godip.Province]bool{}, map[godip.Province]godip.Adjudicator{})
	g.State = s
	v := g.View()
	if v.Adjustments["France"] != 1 || v.Adjustments["England"] != 0 || len(v.Adjustments) != 7 {
		t.Fatalf("adjustments %v", v.Adjustments)
	}
}

// Every registered map's home territory must pass Load's control check (save.go): only
// non-SC land or coastal base provinces, owned by a nation of the map. A sea in it makes
// every save of that map unloadable.
func TestHomeTerritoryPassesLoadRule(t *testing.T) {
	for _, e := range variants.All() {
		g := e.Variant.Graph()
		for p, n := range e.HomeTerritory {
			if !g.Has(p) || p.Super() != p || g.SC(p) != nil || ProvinceKind(g, p) == KindSea || !e.HasNation(n) {
				t.Errorf("%s: home territory %s=%s is not a non-SC land province of a nation (kind %s)", e.ID, p, n, ProvinceKind(g, p))
			}
		}
	}
}
