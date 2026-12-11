package game

import (
	"reflect"
	"sort"
	"testing"

	"github.com/zond/godip"

	"greatpowers/core/variants"
)

// The owner's report: Carthage in ancientmediterranean "took 2 provinces and built 3". These
// tests pin how the engine counts builds there: centres change owner only at the end of Fall,
// the balance is centres minus units, and builds are capped by the free home centres.

func newAncientMed(t *testing.T) *Game {
	t.Helper()
	e, ok := variants.Get("ancientmediterranean")
	if !ok {
		t.Fatal("ancientmediterranean not registered")
	}
	g, err := New("g1", e, Config{Variant: "ancientmediterranean", Seed: 1, Human: "Carthage", BotLevel: LevelRandom})
	if err != nil {
		t.Fatal(err)
	}
	return g
}

// playCarthage submits Carthage's orders, makes every other unit hold and advances to the
// next phase where Carthage has orders.
func playCarthage(t *testing.T, g *Game, list [][]string) StateView {
	t.Helper()
	if sv := g.Submit("Carthage", list); sv.Accepted != len(list) {
		t.Fatalf("%v: submit %+v", PhaseOf(g.State.Phase()), sv.Results)
	}
	holds := map[godip.Nation][][]string{}
	for p, u := range g.State.Units() {
		if u.Nation != "Carthage" {
			holds[u.Nation] = append(holds[u.Nation], []string{string(p), "Hold"})
		}
	}
	for n, l := range holds {
		g.Pending[n] = l
	}
	view, err := g.Advance()
	if err != nil {
		t.Fatal(err)
	}
	return view.State
}

func carthageCentres(v StateView) []string {
	var res []string
	for p, n := range v.SupplyCenters {
		if n == "Carthage" {
			res = append(res, p)
		}
	}
	sort.Strings(res)
	return res
}

func carthageUnits(v StateView) int {
	n := 0
	for _, u := range v.Units {
		if u.Nation == "Carthage" {
			n++
		}
	}
	return n
}

func wantAdjustment(t *testing.T, v StateView) {
	t.Helper()
	if v.Phase.Season != string(godip.Fall) || v.Phase.Type != string(godip.Adjustment) {
		t.Fatalf("phase %+v, want Fall Adjustment", v.Phase)
	}
}

// One unit enters a neutral centre in Spring and stays there in Fall; two more take neutral
// centres in Fall. Carthage then owns 6 centres with 3 units: three builds, one per free
// home centre. "Took 2" counted the Fall captures only.
func TestCarthageBuildsThreeAfterSpringHoldAndTwoFallCaptures(t *testing.T) {
	g := newAncientMed(t)
	v := playCarthage(t, g, [][]string{{"cir", "Move", "num"}, {"tha", "Move", "pun"}, {"car", "Move", "mau"}})
	if got := carthageCentres(v); !reflect.DeepEqual(got, []string{"car", "cir", "tha"}) {
		t.Fatalf("after Spring centres %v: a centre must not change owner in Spring", got)
	}
	v = playCarthage(t, g, [][]string{{"num", "Hold"}, {"pun", "Move", "sic"}, {"mau", "Move", "sag"}})
	wantAdjustment(t, v)
	if got, want := carthageCentres(v), []string{"car", "cir", "num", "sag", "sic", "tha"}; !reflect.DeepEqual(got, want) {
		t.Fatalf("centres %v, want %v", got, want)
	}
	if v.SCCounts["Carthage"] != 6 || carthageUnits(v) != 3 || v.Adjustments["Carthage"] != 3 {
		t.Fatalf("centres %d units %d balance %d, want 6 3 3", v.SCCounts["Carthage"], carthageUnits(v), v.Adjustments["Carthage"])
	}
	tv := g.LegalTree("Carthage")
	if tv.MaxOrders != 3 || tv.MustDisband != 0 {
		t.Fatalf("maxOrders %d mustDisband %d, want 3 0", tv.MaxOrders, tv.MustDisband)
	}
	roots := []string{}
	for r := range tv.Tree {
		roots = append(roots, r)
	}
	sort.Strings(roots)
	if !reflect.DeepEqual(roots, []string{"car", "cir", "tha"}) {
		t.Fatalf("build roots %v, want the three free home centres", roots)
	}
}

// A unit that enters a neutral centre in Spring and leaves it in Fall does not gain it.
func TestCentreLeftInFallIsNotGained(t *testing.T) {
	g := newAncientMed(t)
	playCarthage(t, g, [][]string{{"cir", "Move", "num"}, {"tha", "Move", "pun"}, {"car", "Move", "mau"}})
	v := playCarthage(t, g, [][]string{{"num", "Move", "pha"}, {"pun", "Move", "sic"}, {"mau", "Move", "sag"}})
	wantAdjustment(t, v)
	if owner, ok := v.SupplyCenters["num"]; ok {
		t.Fatalf("num owned by %s, want neutral", owner)
	}
	if got, want := carthageCentres(v), []string{"car", "cir", "sag", "sic", "tha"}; !reflect.DeepEqual(got, want) {
		t.Fatalf("centres %v, want %v", got, want)
	}
	if tv := g.LegalTree("Carthage"); v.SCCounts["Carthage"] != 5 || carthageUnits(v) != 3 || tv.MaxOrders != 2 {
		t.Fatalf("centres %d units %d maxOrders %d, want 5 3 2", v.SCCounts["Carthage"], carthageUnits(v), tv.MaxOrders)
	}
}

// A balance above the number of free home centres is capped at the free home centres.
func TestBuildsCappedByFreeHomeCentres(t *testing.T) {
	f := newAncientMed(t).Save()
	f.Phase = PhaseView{Year: 1, Season: string(godip.Fall), Type: string(godip.Movement)}
	for p, u := range f.Units {
		if u.Nation == "Carthage" {
			delete(f.Units, p)
		}
	}
	// cir is a home centre with a unit on it; tha and car are free.
	f.Units["cir"] = SaveUnit{Nation: "Carthage", Type: "Army"}
	f.Units["pun"] = SaveUnit{Nation: "Carthage", Type: "Fleet"}
	f.Units["mau"] = SaveUnit{Nation: "Carthage", Type: "Army"}
	for _, p := range []string{"num", "sic", "sag", "lep"} {
		f.SupplyCenters[p] = "Carthage"
	}
	e, _ := variants.Get("ancientmediterranean")
	g, err := FromSave("g1", e, f)
	if err != nil {
		t.Fatal(err)
	}
	v := playCarthage(t, g, [][]string{{"cir", "Hold"}, {"pun", "Hold"}, {"mau", "Hold"}})
	wantAdjustment(t, v)
	tv := g.LegalTree("Carthage")
	if v.SCCounts["Carthage"] != 7 || carthageUnits(v) != 3 || v.Adjustments["Carthage"] != 4 {
		t.Fatalf("centres %d units %d balance %d, want 7 3 4", v.SCCounts["Carthage"], carthageUnits(v), v.Adjustments["Carthage"])
	}
	if tv.MaxOrders != 2 {
		t.Fatalf("maxOrders %d, want 2 (free home centres tha, car)", tv.MaxOrders)
	}
	if sv := g.Submit("Carthage", [][]string{{"tha", "Build", "Fleet"}, {"car", "Build", "Army"}, {"cir", "Build", "Army"}}); sv.Accepted != 2 {
		t.Fatalf("accepted %d of three builds, want 2: %+v", sv.Accepted, sv.Results)
	}
}
