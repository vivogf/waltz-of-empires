package game

import (
	"encoding/json"
	"reflect"

	"github.com/zond/godip"

	"greatpowers/core/variants"
)

// ReplayView is one turn of a game's history, rebuilt from the save's history alone (the
// output of Replay): the turn's index among Turns, the reports of its phases as Advance gave
// them (bot think time aside) and the board before its first phase (pendingOrders empty: the
// history keeps the human's orders only in the reports). A turn is what one Advance
// resolved: it starts where the human had orders (without a human, at a phase where some
// nation had orders once the turn already has one).
//
// Diverged: the engine did not reproduce the recorded history up to this turn (an older
// engine's rules, an edited save), or, for the last turn, the board it ends on is not the
// game's. Its phases then carry only what the history records
// (phase, orders with results, centre changes), and Before is null.
type ReplayView struct {
	Turn     int           `json:"turn"`
	Turns    int           `json:"turns"`
	Phases   []PhaseReport `json:"phases"`
	Before   *StateView    `json:"before"`
	Diverged bool          `json:"diverged"`
}

// replayCache is a game's history replayed so far: a separate game played from the start with
// the recorded orders. It only grows with the history, so a Replay after an Advance goes on
// from where the last one stopped.
type replayCache struct {
	g       *Game
	done    int
	reports []PhaseReport
	// starts are the phase indexes where turns start; befores the boards before them.
	starts  []int
	befores []StateView
	// diverged is the first history phase the replay did not reproduce, or -1.
	diverged int
	// hasOrders: the current turn already has a phase where some nation had orders.
	hasOrders bool
}

// Replay returns turn turn of the history (-1: the last). A game with no history has 0 turns.
// It never changes the game or its save.
func (g *Game) Replay(turn int) (ReplayView, error) {
	c, err := g.replayed()
	if err != nil {
		return ReplayView{}, err
	}
	n := len(c.starts)
	if n == 0 && turn == -1 {
		return ReplayView{Turn: -1, Turns: 0, Phases: []PhaseReport{}}, nil
	}
	if turn == -1 {
		turn = n - 1
	}
	if turn < 0 || turn >= n {
		return ReplayView{}, Errorf(CodeBadConfig, "turn %d of %d", turn, n)
	}
	from, to := c.starts[turn], len(c.reports)
	if turn+1 < n {
		to = c.starts[turn+1]
	}
	// Every phase the engine reproduced matches the record, but the board it led to is not the
	// game's (an edited save): the last turn, which ends on that board, cannot be trusted.
	lastOK := c.diverged >= 0 || turn < n-1 || sameBoard(c.g, g)
	v := ReplayView{Turn: turn, Turns: n, Phases: append([]PhaseReport{}, c.reports[from:to]...)}
	if !lastOK || (c.diverged >= 0 && to > c.diverged) {
		v.Diverged = true
		for i := from; i < to; i++ {
			v.Phases[i-from] = recorded(g.History[i])
		}
		return v, nil
	}
	before := c.befores[turn]
	before.GameID = g.ID
	v.Before = &before
	return v, nil
}

func (g *Game) replayed() (*replayCache, error) {
	c := g.replay
	cfg := Config{Variant: g.Entry.ID, Seed: g.Seed, Human: string(g.Human)}
	if c == nil || c.done > len(g.History) {
		rg, err := New(g.ID, g.Entry, cfg)
		if err != nil {
			return nil, err
		}
		c = &replayCache{g: rg, diverged: -1}
	}
	first := c.done == 0 && len(g.History) > 0
	g.extendReplay(c)
	// V1 saves have no opening snapshot. Fleets can also be built later, so
	// accept the old opening only if it reproduces every phase and the board.
	if first && g.Entry.FriendsStart != nil && (c.diverged >= 0 || !sameBoard(c.g, g)) {
		if entry, ok := variants.GetFriends(g.Entry.ID); ok {
			rg, err := New(g.ID, entry, cfg)
			if err != nil {
				return nil, err
			}
			legacy := &replayCache{g: rg, diverged: -1}
			g.extendReplay(legacy)
			if legacy.diverged < 0 && sameBoard(legacy.g, g) {
				c = legacy
			}
		}
	}
	g.replay = c
	return c, nil
}

func (g *Game) extendReplay(c *replayCache) {
	for ; c.done < len(g.History); c.done++ {
		i, h := c.done, g.History[c.done]
		rg := c.g
		if c.diverged < 0 {
			starts := i == 0
			if !starts {
				if rg.Human != "" {
					starts = len(rg.LegalTree(rg.Human).Tree) > 0
				} else {
					starts = c.hasOrders && !rg.phaseEmpty()
				}
			}
			if starts {
				c.starts = append(c.starts, i)
				c.befores = append(c.befores, rg.View())
				c.hasOrders = false
			}
			c.hasOrders = c.hasOrders || !rg.phaseEmpty()
			rep, ok := rg.replayPhase(h)
			if ok {
				c.reports = append(c.reports, rep)
				continue
			}
			c.diverged = i
			if starts {
				// The turn start was found on the replayed board, which still matched.
				c.reports = append(c.reports, recorded(h))
				continue
			}
		} else if i > 0 && (h.Phase.Type == string(godip.Movement) || ordered(h, g.Human)) {
			// Past a divergence the board is unknown: a turn starts at each Movement phase and
			// at a phase where the human gave orders.
			c.starts = append(c.starts, i)
			c.befores = append(c.befores, StateView{})
		}
		c.reports = append(c.reports, recorded(h))
	}
}

// replayPhase resolves the current phase with the orders h records and reports it; false when
// the phase or the outcome is not the one recorded.
func (g *Game) replayPhase(h PhaseSummary) (PhaseReport, bool) {
	if PhaseOf(g.State.Phase()) != h.Phase || g.Finished {
		return PhaseReport{}, false
	}
	orders := h.Orders
	if orders == nil {
		orders = []ReportOrder{}
	}
	rep, err := g.resolve(orders)
	if err != nil {
		return PhaseReport{}, false
	}
	got, err1 := json.Marshal(g.History[len(g.History)-1])
	want, err2 := json.Marshal(h)
	if err1 != nil || err2 != nil || string(got) != string(want) {
		return PhaseReport{}, false
	}
	return rep, true
}

// recorded is the report of a phase as far as the history records it.
func recorded(h PhaseSummary) PhaseReport {
	orders, scs := h.Orders, h.SCChanges
	if orders == nil {
		orders = []ReportOrder{}
	}
	if scs == nil {
		scs = []SCChange{}
	}
	return PhaseReport{
		Phase: h.Phase, Orders: orders, Moves: []MoveView{}, Bounces: []BounceView{},
		Dislodged: []DislodgedReport{}, Retreats: []RetreatView{}, Disbanded: []UnitView{},
		Built: []UnitView{}, SCChanges: scs, BotThinkMs: map[string]int64{},
		Strengths: []MoveStrength{}, Holds: []HoldStrength{}, Supports: []SupportOutcome{},
	}
}

func ordered(h PhaseSummary, human godip.Nation) bool {
	for _, o := range h.Orders {
		if human != "" && o.Nation == string(human) {
			return true
		}
	}
	return false
}

// sameBoard: the same phase, units, supply centres and dislodged units.
func sameBoard(a, b *Game) bool {
	au, as, ad, _, _, _ := a.State.Dump()
	bu, bs, bd, _, _, _ := b.State.Dump()
	return PhaseOf(a.State.Phase()) == PhaseOf(b.State.Phase()) &&
		reflect.DeepEqual(au, bu) && reflect.DeepEqual(as, bs) && reflect.DeepEqual(ad, bd)
}
