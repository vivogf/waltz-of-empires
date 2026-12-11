// Package game holds one game's data and renders it into the JSON contract shapes.
package game

import (
	"sort"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
	"github.com/zond/godip/state"

	"greatpowers/core/variants"
)

// Bot levels accepted in NewGame.
const (
	LevelRandom = "random"
	LevelEasy   = "easy"
	LevelNormal = "normal"
	LevelHard   = "hard"
)

// DefaultLevel is used when NewGame omits botLevel.
const DefaultLevel = LevelNormal

// ValidLevel reports whether l is a known bot level.
func ValidLevel(l string) bool {
	switch l {
	case LevelRandom, LevelEasy, LevelNormal, LevelHard:
		return true
	}
	return false
}

// Game is one live game in the store.
type Game struct {
	ID    string
	Entry *variants.Entry
	Seed  int64
	Human godip.Nation
	// BotLevels has an entry for every non-human nation.
	BotLevels map[godip.Nation]string
	State     *state.State
	// Control holds the cosmetic owner of non-SC land provinces.
	Control map[godip.Province]godip.Nation
	// Pending holds each nation's submitted orders for the current phase as token lists.
	Pending map[godip.Nation][][]string
	// LastYear is the year cap: once a phase of a later year is reached the game is a draw.
	LastYear int
	History  []PhaseSummary
	Winner   godip.Nation
	Finished bool
	Draw     bool
	// replay is the history replayed so far (Replay); never saved.
	replay *replayCache
}

// Config is the decoded NewGame input.
type Config struct {
	Variant   string            `json:"variant"`
	Seed      int64             `json:"seed"`
	Human     string            `json:"human"`
	BotLevel  string            `json:"botLevel"`
	BotLevels map[string]string `json:"botLevels"`
}

// StartState returns the variant's start state. A variant whose start fails is broken, so
// the error is internal.
func StartState(e *variants.Entry) (*state.State, error) {
	s, err := e.Variant.Start()
	if err != nil {
		return nil, Errorf(CodeInternal, "variant %s start: %v", e.ID, err)
	}
	return s, nil
}

// New starts a game from a validated config.
func New(id string, e *variants.Entry, cfg Config) (*Game, error) {
	human := godip.Nation(cfg.Human)
	if human != "" && !e.HasNation(human) {
		return nil, Errorf(CodeUnknownNation, "%s", cfg.Human)
	}
	level := cfg.BotLevel
	if level == "" {
		level = DefaultLevel
	}
	if !ValidLevel(level) {
		return nil, Errorf(CodeBadConfig, "botLevel %q", cfg.BotLevel)
	}
	levels := map[godip.Nation]string{}
	for _, n := range e.Variant.Nations {
		if n != human {
			levels[n] = level
		}
	}
	for n, l := range cfg.BotLevels {
		if !e.HasNation(godip.Nation(n)) {
			return nil, Errorf(CodeUnknownNation, "%s", n)
		}
		if !ValidLevel(l) {
			return nil, Errorf(CodeBadConfig, "botLevels[%s] %q", n, l)
		}
		if godip.Nation(n) != human {
			levels[godip.Nation(n)] = l
		}
	}
	s, err := StartState(e)
	if err != nil {
		return nil, err
	}
	control := e.HomeTerritory
	if control == nil {
		control = DefaultHomeTerritory(e.Variant.Graph())
	}
	ctl := map[godip.Province]godip.Nation{}
	for p, n := range control {
		ctl[p] = n
	}
	return &Game{
		ID:        id,
		Entry:     e,
		Seed:      cfg.Seed,
		Human:     human,
		BotLevels: levels,
		State:     s,
		Control:   ctl,
		Pending:   map[godip.Nation][][]string{},
		LastYear:  e.EffectiveLastYear(s.Phase().Year()),
		History:   []PhaseSummary{},
	}, nil
}

// PhaseView is a phase in the contract.
type PhaseView struct {
	Year   int    `json:"year"`
	Season string `json:"season"`
	Type   string `json:"type"`
}

// PhaseOf renders a godip phase.
func PhaseOf(p godip.Phase) PhaseView {
	return PhaseView{Year: p.Year(), Season: string(p.Season()), Type: string(p.Type())}
}

// DislodgedView is a dislodged unit and where its attacker came from.
type DislodgedView struct {
	Province     string `json:"province"`
	Nation       string `json:"nation"`
	Type         string `json:"type"`
	AttackerFrom string `json:"attackerFrom"`
}

// StateView is the State JSON of the contract.
type StateView struct {
	GameID        string                `json:"gameId"`
	Variant       string                `json:"variant"`
	Seed          int64                 `json:"seed"`
	Human         string                `json:"human"`
	Phase         PhaseView             `json:"phase"`
	Units         []UnitView            `json:"units"`
	Dislodged     []DislodgedView       `json:"dislodged"`
	SupplyCenters map[string]string     `json:"supplyCenters"`
	Control       map[string]string     `json:"control"`
	SCCounts      map[string]int        `json:"scCounts"`
	Adjustments   map[string]int        `json:"adjustments"`
	PendingOrders map[string][][]string `json:"pendingOrders"`
	Winner        string                `json:"winner"`
	Finished      bool                  `json:"finished"`
	Draw          bool                  `json:"draw"`
}

// View renders the game's current state.
func (g *Game) View() StateView {
	s := g.State
	graph := s.Graph()
	units, scs, dislodgeds, dislodgers, _, _ := s.Dump()
	v := StateView{
		GameID:        g.ID,
		Variant:       g.Entry.ID,
		Seed:          g.Seed,
		Human:         string(g.Human),
		Phase:         PhaseOf(s.Phase()),
		Units:         SortedUnits(units),
		Dislodged:     []DislodgedView{},
		SupplyCenters: map[string]string{},
		Control:       ControlView(graph, g.Control, s),
		SCCounts:      map[string]int{},
		Adjustments:   map[string]int{},
		PendingOrders: map[string][][]string{},
		Winner:        string(g.Winner),
		Finished:      g.Finished,
		Draw:          g.Draw,
	}
	attackerOf := map[godip.Province]godip.Province{}
	for attacker, victim := range dislodgers {
		attackerOf[victim.Super()] = attacker.Super()
	}
	for p, u := range dislodgeds {
		v.Dislodged = append(v.Dislodged, DislodgedView{
			Province: string(p), Nation: string(u.Nation), Type: string(u.Type),
			AttackerFrom: string(attackerOf[p.Super()]),
		})
	}
	sort.Slice(v.Dislodged, func(i, j int) bool { return v.Dislodged[i].Province < v.Dislodged[j].Province })
	for _, n := range g.Entry.Variant.Nations {
		v.SCCounts[string(n)] = 0
	}
	for p, n := range scs {
		if n == "" || n == godip.Neutral {
			continue
		}
		v.SupplyCenters[string(p)] = string(n)
		v.SCCounts[string(n)]++
	}
	if s.Phase().Type() == godip.Adjustment {
		for _, n := range g.Entry.Variant.Nations {
			_, _, balance := orders.AdjustmentStatus(s, n)
			v.Adjustments[string(n)] = balance
		}
	}
	for n, list := range g.Pending {
		if len(list) == 0 {
			continue
		}
		cp := make([][]string, len(list))
		copy(cp, list)
		sort.Slice(cp, func(i, j int) bool { return cp[i][0] < cp[j][0] })
		v.PendingOrders[string(n)] = cp
	}
	return v
}
