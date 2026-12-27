package sengoku8

import (
	"maps"
	"testing"
	"time"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
)

func TestOpeningAndTopology(t *testing.T) {
	s, err := Variant.Start()
	if err != nil {
		t.Fatal(err)
	}
	g := s.Graph()
	if len(g.Provinces()) != 81 || len(g.AllSCs()) != 37 || len(s.Units()) != 23 {
		t.Fatalf("wrong opening totals: provinces %d, centres %d, units %d", len(g.Provinces()), len(g.AllSCs()), len(s.Units()))
	}
	if len(s.SupplyCenters()) != 23 || len(g.SCs(godip.Neutral)) != 21 {
		t.Fatalf("wrong centre distribution: %d owned, %d neutral before setup", len(s.SupplyCenters()), len(g.SCs(godip.Neutral)))
	}
	for _, n := range Variant.Nations {
		if len(g.SCs(n)) != 2 {
			t.Errorf("%s: expected two home centres", n)
		}
		for _, p := range g.SCs(n) {
			if s.Units()[p].Nation != n || s.SupplyCenters()[p] != n {
				t.Errorf("%s: missing %s opening unit or centre", p, n)
			}
		}
	}
	for p, u := range s.Units() {
		if u.Nation == godip.Neutral && (u.Type != godip.Army || !NeutralGarrison(p) || s.SupplyCenters()[p] != godip.Neutral) {
			t.Errorf("unexpected neutral unit: %s %v", p, u)
		}
	}
	if s.Units()["ecz"] != (godip.Unit{Nation: asakura, Type: godip.Fleet}) || s.Units()["omi"] != (godip.Unit{Nation: asakura, Type: godip.Army}) {
		t.Fatal("wrong Asakura opening")
	}
	edges := 0
	for _, p := range g.Provinces() {
		for q, flags := range g.Edges(p, false) {
			edges++
			if !maps.Equal(flags, g.Edges(q, false)[p]) {
				t.Errorf("asymmetric flags %s to %s: %v", p, q, flags)
			}
		}
	}
	if edges != 472 {
		t.Fatalf("got %d directed connections, want 472", edges)
	}
}

func TestNeutralHoldCanBeSupportedAndDislodgedWithoutRetreat(t *testing.T) {
	for _, supported := range []bool{true, false} {
		s := blank(newPhase(1570, godip.Spring, godip.Movement))
		if err := s.SetUnits(map[godip.Province]godip.Unit{
			"owa": {Nation: "Oda", Type: godip.Army},
			"ise": {Nation: "Oda", Type: godip.Army},
			"omi": {Nation: asakura, Type: godip.Army},
			"min": {Nation: godip.Neutral, Type: godip.Army},
		}); err != nil {
			t.Fatal(err)
		}
		s.SetSupplyCenters(map[godip.Province]godip.Nation{"min": godip.Neutral})
		move := map[godip.Province]godip.Adjudicator{
			"owa": orders.Move("owa", "min"),
			"ise": orders.SupportMove("ise", "owa", "min"),
		}
		if supported {
			move["omi"] = orders.SupportHold("omi", "min")
		}
		s.SetOrders(move)
		if err := s.Next(); err != nil {
			t.Fatal(err)
		}
		if supported {
			if s.Units()["min"].Nation != godip.Neutral || s.ForceDisbands()["min"] {
				t.Fatal("supported neutral hold did not withstand the attack")
			}
			continue
		}
		if s.Units()["min"].Nation != "Oda" || !s.ForceDisbands()["min"] || len(s.Dislodgeds()) != 0 {
			t.Fatal("dislodged neutral army was not immediately removed")
		}
		// A neutral centre left vacant at adjustment never spawns a new army.
		adjustment := blank(newPhase(1570, godip.Fall, godip.Adjustment)).SetSupplyCenters(s.SupplyCenters())
		if err := adjustment.Next(); err != nil {
			t.Fatal(err)
		}
		if _, _, exists := adjustment.Unit("min"); exists {
			t.Fatal("neutral army respawned")
		}
	}
}

func TestBuildAnywhereUsesOwnedVacantCentres(t *testing.T) {
	s := blank(newPhase(1570, godip.Fall, godip.Adjustment))
	s.SetSupplyCenters(map[godip.Province]godip.Nation{"owa": "Oda", "min": "Oda", "mus": godip.Neutral})
	if err := s.SetUnit("owa", godip.Unit{Nation: "Oda", Type: godip.Army}); err != nil {
		t.Fatal(err)
	}
	if owner, err := orders.BuildAnywhere("min", godip.Army, time.Time{}).Validate(s); err != nil || owner != "Oda" {
		t.Fatalf("cannot build in a captured centre: %s %v", owner, err)
	}
	if _, err := orders.BuildAnywhere("min", godip.Fleet, time.Time{}).Validate(s); err == nil {
		t.Fatal("fleet accepted inland")
	}
}
