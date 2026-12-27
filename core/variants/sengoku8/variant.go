// Package sengoku8 adapts godip's Sengoku graph to the eight-clan offline scenario.
package sengoku8

import (
	"maps"
	"slices"

	"github.com/zond/godip"
	"github.com/zond/godip/state"
	"github.com/zond/godip/variants/classical"
	"github.com/zond/godip/variants/common"
	"github.com/zond/godip/variants/sengoku"
)

const (
	ID                   = "sengoku8"
	asakura godip.Nation = "Asakura"
)

var Variant = makeVariant()

func makeVariant() common.Variant {
	base := sengoku.SengokuVariant
	base.Nations = slices.Insert(slices.Clone(base.Nations), 4, asakura)
	base.Graph = board
	base.Start = start
	base.Blank = blank
	base.Phase = newPhase
	base.SVGMap, base.SVGUnits, base.SVGFlags = nil, nil, nil
	base.NationColors = maps.Clone(base.NationColors)
	base.NationColors[asakura] = "#804D30"
	return base
}

func board() godip.Graph {
	g := sengoku.SengokuGraph()
	g.Prov("ecz").SC(asakura)
	g.Prov("omi").SC(asakura)
	return g
}

// NeutralGarrison identifies a province that can contain a standing neutral army.
func NeutralGarrison(p godip.Province) bool {
	switch p {
	case "hiz", "bug", "izm", "biz", "yas", "min", "mus":
		return true
	default:
		return false
	}
}

func start() (*state.State, error) {
	opening, err := sengoku.SengokuStart()
	if err != nil {
		return nil, err
	}
	units := maps.Clone(opening.Units())
	centres := maps.Clone(opening.SupplyCenters())
	units["ecz"] = godip.Unit{Nation: asakura, Type: godip.Fleet}
	units["omi"] = godip.Unit{Nation: asakura, Type: godip.Army}
	centres["ecz"], centres["omi"] = asakura, asakura

	s := blank(newPhase(1570, godip.Spring, godip.Movement))
	if err := s.SetUnits(units); err != nil {
		return nil, err
	}
	return s.SetSupplyCenters(centres), nil
}

func blank(p godip.Phase) *state.State {
	// The standard movement default is Hold. No neutral adjustment orders are generated.
	return state.New(board(), p, classical.BackupRule, map[godip.Flag]bool{godip.Anywhere: true}, nil)
}

type phase struct{ godip.Phase }

func newPhase(year int, season godip.Season, kind godip.PhaseType) godip.Phase {
	return phase{sengoku.Phase(year, season, kind)}
}

func (p phase) Next() godip.Phase { return phase{p.Phase.Next()} }

func (p phase) PostProcess(s godip.State) error {
	if p.Type() == godip.Movement {
		for province, unit := range s.Dislodgeds() {
			if unit.Nation == godip.Neutral {
				s.RemoveDislodged(province)
				s.ForceDisband(province)
			}
		}
	}
	return p.Phase.PostProcess(s)
}
