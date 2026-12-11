package heuristic

import (
	"fmt"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/ancientmediterranean"
	"greatpowers/core/bot"
)

// Replay the exact product decision seeds, checking Validate rather than trusting Options.
func TestAncientMediterraneanConvoySeedLegality(t *testing.T) {
	v := ancientmediterranean.AncientMediterraneanVariant
	for _, seed := range []int64{6000023, 6000001, 6000002} {
		t.Run(fmt.Sprint(seed), func(t *testing.T) {
			s, err := v.Start()
			if err != nil {
				t.Fatal(err)
			}
			for s.Phase().Year() <= 12 && v.SoloWinner(s) == "" {
				s.SetOrders(checkPhase(t, v, s, Normal(v.Parser), seed))
				if err := s.Next(); err != nil {
					t.Fatal(err)
				}
			}
		})
	}
}

// A fleet in a convoyable coastal province can also be the army's landing endpoint.
func TestConvoyCandidatesValidateAtOccupiedArchipelago(t *testing.T) {
	v := ancientmediterranean.AncientMediterraneanVariant
	s := v.Blank(v.Phase(7, godip.Fall, godip.Movement))
	if err := s.SetUnits(map[godip.Province]godip.Unit{
		"sag": {Type: godip.Army, Nation: ancientmediterranean.Carthage},
		"ber": {Type: godip.Fleet, Nation: ancientmediterranean.Carthage},
		"bal": {Type: godip.Fleet, Nation: ancientmediterranean.Carthage},
	}); err != nil {
		t.Fatal(err)
	}
	paths := [][]string{{"ber", "Hold"}, {"ber", "Convoy", "sag", "bal"}}
	offered := false
	for _, path := range bot.OptionPaths(s.Phase().Options(s, ancientmediterranean.Carthage)) {
		if fmt.Sprint(path) == fmt.Sprint(paths[1]) {
			offered = true
		}
	}
	if !offered {
		t.Fatal("regression setup no longer offers the invalid convoy")
	}
	w := newWorld(newTopology(s.Graph()), s, ancientmediterranean.Carthage, Params{}, nil)
	for _, path := range paths {
		c, ok := w.parseCand(path)
		if !ok {
			continue
		}
		o, err := v.Parser.Parse(c.tokens)
		if err != nil {
			t.Fatal(err)
		}
		if n, err := o.Validate(s); err != nil || n != ancientmediterranean.Carthage {
			t.Fatalf("candidate %v validates as %s: %v", path, n, err)
		}
	}
	// The sea route is valid when Baleares is empty: do not ban this destination.
	s.RemoveUnit("bal")
	w = newWorld(newTopology(s.Graph()), s, ancientmediterranean.Carthage, Params{}, nil)
	if _, ok := w.parseCand(paths[1]); !ok {
		t.Fatal("valid convoy to empty archipelago was rejected")
	}
}
