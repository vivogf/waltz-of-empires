package sengoku8

import (
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
)

type crossingCase struct {
	a, b         godip.Province
	sea          godip.Province
	extraSupport godip.Province // land neighbor of b (not a) to verify support vs defender
}

var sixCrossings = []crossingCase{
	{a: "awa", b: "kii", sea: "osa", extraSupport: "kaw"},
	{a: "bit", b: "sau", sea: "inl", extraSupport: "awa"},
	{a: "bug", b: "iyo", sea: "bus", extraSupport: "toa"},
	{a: "chi", b: "nag", sea: "kan", extraSupport: "suo"},
	{a: "iyo", b: "suo", sea: "inl", extraSupport: "nag"},
	{a: "mik", b: "shi", sea: "tse", extraSupport: "ise"},
}

func TestAllSixStraitCrossingsMoveAndSupport(t *testing.T) {
	for _, c := range sixCrossings {
		for _, unitType := range []godip.UnitType{godip.Army, godip.Fleet} {
			for _, dir := range [][2]godip.Province{{c.a, c.b}, {c.b, c.a}} {
				from, to := dir[0], dir[1]
				t.Run(string(from)+"_"+string(to)+"_"+string(unitType), func(t *testing.T) {
					s := blank(newPhase(1570, godip.Spring, godip.Movement))
					if err := s.SetUnits(map[godip.Province]godip.Unit{
						from:  {Nation: "Oda", Type: unitType},
						c.sea: {Nation: "Mori", Type: godip.Fleet},
					}); err != nil {
						t.Fatal(err)
					}
					s.SetOrders(map[godip.Province]godip.Adjudicator{
						from:  orders.Move(from, to),
						c.sea: orders.Hold(c.sea),
					})
					if err := s.Next(); err != nil {
						t.Fatal(err)
					}
					u, ok := s.Units()[to]
					if !ok || u.Nation != "Oda" || u.Type != unitType {
						t.Fatalf("%s %s->%s blocked or failed (sea=%s): units=%v", unitType, from, to, c.sea, s.Units())
					}
					if _, still := s.Units()[from]; still {
						t.Fatalf("unit remained in %s after crossing to %s", from, to)
					}
				})
			}
		}

		// Verify direct SupportMove across the crossing dislodges defender on b,
		// AND SupportHold across the crossing defends b against a supported attack.
		for _, supType := range []godip.UnitType{godip.Army, godip.Fleet} {
			t.Run("support_"+string(c.a)+"_to_"+string(c.b)+"_"+string(supType), func(t *testing.T) {
				// SupportMove: extraSupport attacks b, supported by a across crossing.
				s := blank(newPhase(1570, godip.Spring, godip.Movement))
				if err := s.SetUnits(map[godip.Province]godip.Unit{
					c.a:            {Nation: "Oda", Type: supType},
					c.extraSupport: {Nation: "Oda", Type: godip.Army},
					c.b:            {Nation: "Hojo", Type: godip.Army},
					c.sea:          {Nation: "Mori", Type: godip.Fleet},
				}); err != nil {
					t.Fatal(err)
				}
				s.SetOrders(map[godip.Province]godip.Adjudicator{
					c.a:            orders.SupportMove(c.a, c.extraSupport, c.b),
					c.extraSupport: orders.Move(c.extraSupport, c.b),
					c.b:            orders.Hold(c.b),
					c.sea:          orders.Hold(c.sea),
				})
				if err := s.Next(); err != nil {
					t.Fatal(err)
				}
				if s.Units()[c.b].Nation != "Oda" {
					t.Fatalf("cross-strait SupportMove %s supporting %s->%s failed: units=%v", c.a, c.extraSupport, c.b, s.Units())
				}
				if d, ok := s.Dislodgeds()[c.b]; !ok || d.Nation != "Hojo" {
					t.Fatalf("expected Hojo dislodged in %s, got %v", c.b, s.Dislodgeds())
				}

				// SupportHold: a defends b across crossing against 2v2 attack (bounce).
				s2 := blank(newPhase(1570, godip.Spring, godip.Movement))
				if err := s2.SetUnits(map[godip.Province]godip.Unit{
					c.a:            {Nation: "Hojo", Type: supType},
					c.b:            {Nation: "Hojo", Type: godip.Army},
					c.extraSupport: {Nation: "Oda", Type: godip.Army},
					c.sea:          {Nation: "Oda", Type: godip.Fleet},
				}); err != nil {
					t.Fatal(err)
				}
				s2.SetOrders(map[godip.Province]godip.Adjudicator{
					c.a:            orders.SupportHold(c.a, c.b),
					c.b:            orders.Hold(c.b),
					c.extraSupport: orders.Move(c.extraSupport, c.b),
					c.sea:          orders.SupportMove(c.sea, c.extraSupport, c.b),
				})
				if err := s2.Next(); err != nil {
					t.Fatal(err)
				}
				if s2.Units()[c.b].Nation != "Hojo" || len(s2.Dislodgeds()) != 0 {
					t.Fatalf("cross-strait SupportHold %s->%s (with sea support) failed: units=%v dislodged=%v", c.a, c.b, s2.Units(), s2.Dislodgeds())
				}
			})
		}
	}
}

func TestMovesSupportsCutsAndSelfDislodgement(t *testing.T) {
	// Army rejected from moving onto sea zones; Fleet rejected from moving onto landlocked provinces.
	armyToSea := [][2]godip.Province{
		{"set", "osa"}, {"aki", "inl"}, {"nag", "kan"}, {"suo", "sus"}, {"mik", "tse"}, {"izu", "sab"},
	}
	for _, pair := range armyToSea {
		s := blank(newPhase(1570, godip.Spring, godip.Movement))
		if err := s.SetUnit(pair[0], godip.Unit{Nation: "Oda", Type: godip.Army}); err != nil {
			t.Fatal(err)
		}
		if _, err := orders.Move(pair[0], pair[1]).Validate(s); err == nil {
			t.Errorf("army move %s->%s (sea) was unexpectedly allowed", pair[0], pair[1])
		}
	}
	fleetToInland := [][2]godip.Province{
		{"ecz", "omi"}, {"har", "yas"}, {"kii", "yat"}, {"owa", "min"}, {"etc", "hid"},
		{"ecg", "nos"}, {"sur", "sos"}, {"saa", "kai"}, {"shs", "mus"}, {"ecg", "koz"}, {"hit", "sht"},
	}
	for _, pair := range fleetToInland {
		s := blank(newPhase(1570, godip.Spring, godip.Movement))
		if err := s.SetUnit(pair[0], godip.Unit{Nation: "Oda", Type: godip.Fleet}); err != nil {
			t.Fatal(err)
		}
		if _, err := orders.Move(pair[0], pair[1]).Validate(s); err == nil {
			t.Errorf("fleet move %s->%s (inland) was unexpectedly allowed", pair[0], pair[1])
		}
	}

	// Supported attack (2v1) dislodges enemy and opens Retreat phase; also bounce set & kaw in har.
	s2 := blank(newPhase(1570, godip.Spring, godip.Movement))
	if err := s2.SetUnits(map[godip.Province]godip.Unit{
		"omi": {Nation: asakura, Type: godip.Army},
		"ise": {Nation: asakura, Type: godip.Army},
		"yas": {Nation: "Oda", Type: godip.Army},
		"set": {Nation: "Hojo", Type: godip.Army},
		"biz": {Nation: "Mori", Type: godip.Army},
	}); err != nil {
		t.Fatal(err)
	}
	s2.SetOrders(map[godip.Province]godip.Adjudicator{
		"omi": orders.Move("omi", "yas"),
		"ise": orders.SupportMove("ise", "omi", "yas"),
		"yas": orders.Hold("yas"),
		"set": orders.Move("set", "har"),
		"biz": orders.Move("biz", "har"),
	})
	if err := s2.Next(); err != nil {
		t.Fatal(err)
	}
	if s2.Phase().Type() != godip.Retreat {
		t.Fatalf("expected Retreat phase after dislodging yas, got %v", s2.Phase())
	}
	if _, err := orders.Move("yas", "omi").Validate(s2); err == nil {
		t.Fatal("retreat into attacker origin omi was unexpectedly valid")
	}
	if _, err := orders.Move("yas", "har").Validate(s2); err == nil {
		t.Fatal("retreat into embattled bounce province har was unexpectedly valid")
	}
	// Resolve valid retreat yas->kaw and confirm state transition.
	if err := s2.SetOrder("yas", orders.Move("yas", "kaw")); err != nil {
		t.Fatal(err)
	}
	if err := s2.Next(); err != nil {
		t.Fatal(err)
	}
	if s2.Units()["kaw"].Nation != "Oda" || s2.Units()["yas"].Nation != asakura {
		t.Fatalf("resolved retreat yas->kaw failed: units=%v", s2.Units())
	}

	// Cut support: third party attacks supporter ise -> 2v1 drops to 1v1 bounce.
	s3 := blank(newPhase(1570, godip.Spring, godip.Movement))
	if err := s3.SetUnits(map[godip.Province]godip.Unit{
		"omi": {Nation: asakura, Type: godip.Army},
		"ise": {Nation: asakura, Type: godip.Army},
		"yas": {Nation: "Oda", Type: godip.Army},
		"owa": {Nation: "Oda", Type: godip.Army},
	}); err != nil {
		t.Fatal(err)
	}
	s3.SetOrders(map[godip.Province]godip.Adjudicator{
		"omi": orders.Move("omi", "yas"),
		"ise": orders.SupportMove("ise", "omi", "yas"),
		"yas": orders.Hold("yas"),
		"owa": orders.Move("owa", "ise"), // third-party attack cuts ise's support!
	})
	if err := s3.Next(); err != nil {
		t.Fatal(err)
	}
	if s3.Units()["yas"].Nation != "Oda" || len(s3.Dislodgeds()) != 0 {
		t.Fatalf("cut support failed to prevent dislodgement: units=%v dislodged=%v", s3.Units(), s3.Dislodgeds())
	}

	// Attack FROM the targeted province (yas -> ise) does NOT cut support unless it dislodges.
	s4 := blank(newPhase(1570, godip.Spring, godip.Movement))
	if err := s4.SetUnits(map[godip.Province]godip.Unit{
		"omi": {Nation: asakura, Type: godip.Army},
		"ise": {Nation: asakura, Type: godip.Army},
		"yas": {Nation: "Oda", Type: godip.Army},
	}); err != nil {
		t.Fatal(err)
	}
	s4.SetOrders(map[godip.Province]godip.Adjudicator{
		"omi": orders.Move("omi", "yas"),
		"ise": orders.SupportMove("ise", "omi", "yas"),
		"yas": orders.Move("yas", "ise"),
	})
	if err := s4.Next(); err != nil {
		t.Fatal(err)
	}
	if s4.Units()["yas"].Nation != asakura || s4.Dislodgeds()["yas"].Nation != "Oda" {
		t.Fatalf("attack from target unexpectedly cut support: units=%v dislodged=%v", s4.Units(), s4.Dislodgeds())
	}

	// Self-dislodgement forbidden: Oda cannot dislodge Oda or support opponent to dislodge Oda.
	s5 := blank(newPhase(1570, godip.Spring, godip.Movement))
	if err := s5.SetUnits(map[godip.Province]godip.Unit{
		"owa": {Nation: "Oda", Type: godip.Army},
		"min": {Nation: "Oda", Type: godip.Army},
		"ise": {Nation: "Oda", Type: godip.Army},
		"omi": {Nation: asakura, Type: godip.Army},
	}); err != nil {
		t.Fatal(err)
	}
	s5.SetOrders(map[godip.Province]godip.Adjudicator{
		"owa": orders.Move("owa", "min"),
		"ise": orders.SupportMove("ise", "owa", "min"),
		"min": orders.Hold("min"),
	})
	if err := s5.Next(); err != nil {
		t.Fatal(err)
	}
	if s5.Units()["min"].Nation != "Oda" || len(s5.Dislodgeds()) != 0 {
		t.Fatalf("self-dislodgement occurred: units=%v dislodged=%v", s5.Units(), s5.Dislodgeds())
	}

	s6 := blank(newPhase(1570, godip.Spring, godip.Movement))
	if err := s6.SetUnits(map[godip.Province]godip.Unit{
		"owa": {Nation: "Oda", Type: godip.Army},
		"min": {Nation: "Oda", Type: godip.Army},
		"omi": {Nation: asakura, Type: godip.Army},
	}); err != nil {
		t.Fatal(err)
	}
	s6.SetOrders(map[godip.Province]godip.Adjudicator{
		"omi": orders.Move("omi", "min"),
		"owa": orders.SupportMove("owa", "omi", "min"),
		"min": orders.Hold("min"),
	})
	if err := s6.Next(); err != nil {
		t.Fatal(err)
	}
	if s6.Units()["min"].Nation != "Oda" || len(s6.Dislodgeds()) != 0 {
		t.Fatalf("friendly support unexpectedly dislodged own unit: units=%v dislodged=%v", s6.Units(), s6.Dislodgeds())
	}
	// Positive control: identical support from a third clan (Hojo) DOES dislodge Oda in min.
	s6b := blank(newPhase(1570, godip.Spring, godip.Movement))
	if err := s6b.SetUnits(map[godip.Province]godip.Unit{
		"owa": {Nation: "Hojo", Type: godip.Army},
		"min": {Nation: "Oda", Type: godip.Army},
		"omi": {Nation: asakura, Type: godip.Army},
	}); err != nil {
		t.Fatal(err)
	}
	s6b.SetOrders(map[godip.Province]godip.Adjudicator{
		"omi": orders.Move("omi", "min"),
		"owa": orders.SupportMove("owa", "omi", "min"),
		"min": orders.Hold("min"),
	})
	if err := s6b.Next(); err != nil {
		t.Fatal(err)
	}
	if s6b.Units()["min"].Nation != asakura || s6b.Dislodgeds()["min"].Nation != "Oda" {
		t.Fatalf("third-power support positive control failed: units=%v dislodged=%v", s6b.Units(), s6b.Dislodgeds())
	}
}

func TestConvoysAndConvoyDisruption(t *testing.T) {
	// Single-sea convoy across Seto Inland Sea: aki -> inl -> iyo.
	s := blank(newPhase(1570, godip.Spring, godip.Movement))
	if err := s.SetUnits(map[godip.Province]godip.Unit{
		"aki": {Nation: "Mori", Type: godip.Army},
		"inl": {Nation: "Mori", Type: godip.Fleet},
		"iyo": {Nation: "Chosokabe", Type: godip.Army},
		"sus": {Nation: "Mori", Type: godip.Fleet},
	}); err != nil {
		t.Fatal(err)
	}
	s.SetOrders(map[godip.Province]godip.Adjudicator{
		"aki": orders.Move("aki", "iyo"),
		"inl": orders.Convoy("inl", "aki", "iyo"),
		"sus": orders.SupportMove("sus", "aki", "iyo"),
		"iyo": orders.Hold("iyo"),
	})
	if err := s.Next(); err != nil {
		t.Fatal(err)
	}
	if s.Units()["iyo"].Nation != "Mori" || s.Units()["iyo"].Type != godip.Army {
		t.Fatalf("single-sea convoy aki->inl->iyo failed: units=%v", s.Units())
	}
	if s.Dislodgeds()["iyo"].Nation != "Chosokabe" || s.Units()["inl"].Nation != "Mori" || s.Units()["sus"].Nation != "Mori" {
		t.Fatalf("convoy side-effects wrong: units=%v dislodged=%v", s.Units(), s.Dislodgeds())
	}

	// Non-dislodging (1v1) attack on convoying fleet must NOT disrupt convoy.
	sBounce := blank(newPhase(1570, godip.Spring, godip.Movement))
	if err := sBounce.SetUnits(map[godip.Province]godip.Unit{
		"aki": {Nation: "Mori", Type: godip.Army},
		"inl": {Nation: "Mori", Type: godip.Fleet},
		"osa": {Nation: "Oda", Type: godip.Fleet},
	}); err != nil {
		t.Fatal(err)
	}
	sBounce.SetOrders(map[godip.Province]godip.Adjudicator{
		"aki": orders.Move("aki", "iyo"),
		"inl": orders.Convoy("inl", "aki", "iyo"),
		"osa": orders.Move("osa", "inl"),
	})
	if err := sBounce.Next(); err != nil {
		t.Fatal(err)
	}
	if sBounce.Units()["iyo"].Nation != "Mori" || sBounce.Units()["inl"].Nation != "Mori" {
		t.Fatalf("non-dislodging attack disrupted convoy: units=%v", sBounce.Units())
	}

	// Multi-sea chain convoy: mut -> npo -> pac -> kaz.
	s2 := blank(newPhase(1570, godip.Spring, godip.Movement))
	if err := s2.SetUnits(map[godip.Province]godip.Unit{
		"mut": {Nation: "Uesugi", Type: godip.Army},
		"npo": {Nation: "Uesugi", Type: godip.Fleet},
		"pac": {Nation: "Uesugi", Type: godip.Fleet},
	}); err != nil {
		t.Fatal(err)
	}
	s2.SetOrders(map[godip.Province]godip.Adjudicator{
		"mut": orders.Move("mut", "kaz"),
		"npo": orders.Convoy("npo", "mut", "kaz"),
		"pac": orders.Convoy("pac", "mut", "kaz"),
	})
	if err := s2.Next(); err != nil {
		t.Fatal(err)
	}
	if s2.Units()["kaz"].Nation != "Uesugi" || s2.Units()["kaz"].Type != godip.Army {
		t.Fatalf("multi-sea convoy mut->npo->pac->kaz failed: units=%v", s2.Units())
	}
	if _, still := s2.Units()["mut"]; still || s2.Units()["npo"].Nation != "Uesugi" || s2.Units()["pac"].Nation != "Uesugi" {
		t.Fatalf("multi-sea convoy origin/fleets wrong: units=%v", s2.Units())
	}

	// Dislodging the convoying fleet disrupts the convoy so army stays in aki.
	s3 := blank(newPhase(1570, godip.Spring, godip.Movement))
	if err := s3.SetUnits(map[godip.Province]godip.Unit{
		"aki": {Nation: "Mori", Type: godip.Army},
		"inl": {Nation: "Mori", Type: godip.Fleet},
		"osa": {Nation: "Oda", Type: godip.Fleet},
		"sau": {Nation: "Oda", Type: godip.Fleet},
	}); err != nil {
		t.Fatal(err)
	}
	s3.SetOrders(map[godip.Province]godip.Adjudicator{
		"aki": orders.Move("aki", "iyo"),
		"inl": orders.Convoy("inl", "aki", "iyo"),
		"osa": orders.Move("osa", "inl"),
		"sau": orders.SupportMove("sau", "osa", "inl"),
	})
	if err := s3.Next(); err != nil {
		t.Fatal(err)
	}
	if s3.Units()["aki"].Nation != "Mori" {
		t.Fatalf("disrupted convoy still moved army out of aki: units=%v", s3.Units())
	}
	if _, ok := s3.Units()["iyo"]; ok {
		t.Fatalf("disrupted convoy unexpectedly landed in iyo: units=%v", s3.Units())
	}
	if s3.Dislodgeds()["inl"].Nation != "Mori" {
		t.Fatalf("expected convoying fleet in inl to be dislodged: %v", s3.Dislodgeds())
	}
}
