// Package veyrnel defines the original six-power board for Waltz of Empires.
package veyrnel

import (
	"fmt"

	"github.com/zond/godip"
	"github.com/zond/godip/graph"
	"github.com/zond/godip/state"
	"github.com/zond/godip/variants/classical"
	"github.com/zond/godip/variants/common"
)

const StartYear = 3018

const (
	Seymora godip.Nation = "Seymora"
	Avelmar godip.Nation = "Avelmar"
	Nelvaris godip.Nation = "Nelvaris"
	Tulmara  godip.Nation = "Tulmara"
	Orsent godip.Nation = "Orsent"
	Tavrenia godip.Nation = "Tavrenia"
)

type province struct {
	id     godip.Province
	name   string
	kind   string
	centre godip.Nation
	start  godip.UnitType
}

type border struct {
	a, b      godip.Province
	land, sea bool
}

// Nations lists the six powers in board order.
var Nations = []godip.Nation{Seymora, Avelmar, Nelvaris, Tulmara, Orsent, Tavrenia}

var Variant = common.Variant{
	Name:              "Veyrnel",
	Graph:             Graph,
	Start:             Start,
	Blank:             Blank,
	Phase:             classical.NewPhase,
	Parser:            classical.Parser,
	Nations:           Nations,
	PhaseTypes:        classical.PhaseTypes,
	Seasons:           classical.Seasons,
	UnitTypes:         classical.UnitTypes,
	SoloWinner:        common.SCCountWinner(SoloSCs),
	SoloSCCount:       func(*state.State) int { return SoloSCs },
	ProvinceLongNames: provinceNames(),
	CreatedBy:         "Waltz of Empires",
}

func provinceNames() map[godip.Province]string {
	names := make(map[godip.Province]string, len(board))
	for _, p := range board {
		names[p.id] = p.name
	}
	return names
}

func Graph() godip.Graph {
	g := graph.New()
	for _, p := range board {
		node := g.Prov(p.id)
		switch p.kind {
		case "land":
			node.Flag(godip.Land)
		case "coastal":
			node.Flag(godip.Coast...)
		case "sea":
			node.Flag(godip.Sea)
		default:
			panic(fmt.Sprintf("veyrnel: unknown terrain %q at %s", p.kind, p.id))
		}
		if p.centre != "" {
			node.SC(p.centre)
		}
	}
	for _, b := range links {
		flags := make([]godip.Flag, 0, 2)
		if b.land {
			flags = append(flags, godip.Land)
		}
		if b.sea {
			flags = append(flags, godip.Sea)
		}
		g.Prov(b.a).Conn(b.b, flags...)
		g.Prov(b.b).Conn(b.a, flags...)
	}
	return g
}

func Blank(p godip.Phase) *state.State {
	return state.New(Graph(), p, classical.BackupRule, nil, nil)
}

func Start() (*state.State, error) {
	s := Blank(classical.NewPhase(StartYear, godip.Spring, godip.Movement))
	units := map[godip.Province]godip.Unit{}
	centres := map[godip.Province]godip.Nation{}
	for _, p := range board {
		// Neutral centres exist on the graph. Save represents them as unowned.
		if p.centre != "" && p.centre != godip.Neutral {
			centres[p.id] = p.centre
		}
		if p.start != "" {
			units[p.id] = godip.Unit{Type: p.start, Nation: p.centre}
		}
	}
	if err := s.SetUnits(units); err != nil {
		return nil, err
	}
	return s.SetSupplyCenters(centres), nil
}
