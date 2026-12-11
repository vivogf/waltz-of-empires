// Package search is the product bot behind the "hard" level: a sampling look-ahead over
// diverse candidate order sets in Movement phases.
//
// The skeleton follows the bench's search (bots/bot/search.go, our own code): draw own
// candidate order sets and drop duplicates; draw opponent order sets once and score every
// candidate against the same samples (common random numbers, a paired comparison); roll each
// pair forward and keep the candidate with the best summed score. The four roles the bench
// filled with a third-party bot are our own types in this package, built on the heuristic
// bot (core/bot/heuristic):
//
//   - own candidate generator: Planner with pinned top-k moves and extra noise (diverse);
//   - opponent model: Planner with the normal level's planner and more noise;
//   - rollout policy (and every non-Movement phase of the hard bot): Heuristic;
//   - position scoring: Value (centres, units and the heuristic's positional value).
//
// Budgets are fixed counts, never time, and every random draw comes from the rng passed to
// Orders in a fixed order, so a decision depends only on the position and the seed.
package search

import (
	"math/rand"
	"sort"
	"strings"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
	"github.com/zond/godip/state"
	"github.com/zond/godip/variants/classical"
	"github.com/zond/godip/variants/common"

	"greatpowers/core/bot"
	"greatpowers/core/bot/heuristic"
)

// Decision is what one decision computes once and shares with every role: the position the
// bot is asked about, the graph model and the legal order paths of each nation there.
type Decision struct {
	S     *state.State
	Model *heuristic.Model
	paths map[godip.Nation][][]string
}

// NewDecision prepares a decision on s.
func NewDecision(s *state.State) *Decision {
	return &Decision{S: s, Model: heuristic.NewModel(s.Graph()), paths: map[godip.Nation][][]string{}}
}

// Paths returns the option paths of nat in the decision's position (computed once).
func (d *Decision) Paths(nat godip.Nation) [][]string {
	p, ok := d.paths[nat]
	if !ok {
		p = bot.OptionPaths(d.S.Phase().Options(d.S, nat))
		d.paths[nat] = p
	}
	return p
}

// pathsIn returns the option paths of nat in s (cached when s is the decision's position).
func (d *Decision) pathsIn(s *state.State, nat godip.Nation) [][]string {
	if s == d.S {
		return d.Paths(nat)
	}
	return bot.OptionPaths(s.Phase().Options(s, nat))
}

// Generator draws one Movement order set (parser tokens, each a legal options path) for nat
// in the decision's position. It is used both for the bot's own candidates and as the
// opponent model.
type Generator interface {
	Draw(d *Decision, nat godip.Nation, rng *rand.Rand) [][]string
}

// Fallback plays nat in any phase of any position s: the rollout policy for every nation,
// and the hard bot's own policy outside Movement phases.
type Fallback interface {
	Tokens(d *Decision, s *state.State, nat godip.Nation, rng *rand.Rand) [][]string
}

// Evaluator scores a position a rollout reached, for nat; higher is better.
type Evaluator interface {
	Score(d *Decision, s *state.State, nat godip.Nation) float64
}

// Planner is a Generator: the heuristic movement planner with its own parameters.
type Planner struct{ P heuristic.Params }

// Draw plans nat's orders in the decision's position.
func (p Planner) Draw(d *Decision, nat godip.Nation, rng *rand.Rand) [][]string {
	return d.Model.Plan(d.S, nat, d.Paths(nat), p.P, rng)
}

// Heuristic is a Fallback: the heuristic bot with the given parameters, on any phase.
type Heuristic struct{ P heuristic.Params }

// Tokens plans nat's orders in s.
func (h Heuristic) Tokens(d *Decision, s *state.State, nat godip.Nation, rng *rand.Rand) [][]string {
	return d.Model.Plan(s, nat, d.pathsIn(s, nat), h.P, rng)
}

// Value is an Evaluator: SC weight per owned supply centre, Unit per own unit, plus Pos times
// the heuristic's positional value (heuristic.Model.Position). In an Adjustment phase the
// units include the pending builds or disbands.
type Value struct{ SC, Unit, Pos float64 }

// Score values s for nat.
func (v Value) Score(d *Decision, s *state.State, nat godip.Nation) float64 {
	scs, units := 0, 0
	for _, n := range s.SupplyCenters() {
		if n == nat {
			scs++
		}
	}
	for _, u := range s.Units() {
		if u.Nation == nat {
			units++
		}
	}
	if s.Phase().Type() == godip.Adjustment {
		units += bot.AdjustmentBalance(s, nat)
	}
	return float64(v.SC*float64(scs)) + float64(v.Unit*float64(units)) + float64(v.Pos*d.Model.Position(s, nat))
}

// Search is the sampling look-ahead bot.
type Search struct {
	Level  string
	Parser orders.Parser
	// Blank, if set, makes the empty state of the variant for a phase (common.Variant.Blank)
	// that a rollout copies the position into. Nil shares the position's graph and flags with
	// godip's classical backup rule and no neutral orders, which is what every registered
	// variant's Blank does, without rebuilding the graph for every rollout
	// (TestCopyStateMatchesBlank checks this for each variant).
	Blank func(godip.Phase) *state.State
	// Gen draws own candidates, Opp draws opponent order sets, Roll plays rollouts and the
	// non-Movement phases, Eval scores the positions rollouts reach.
	Gen  Generator
	Opp  Generator
	Roll Fallback
	Eval Evaluator
	// Candidates is the number of own order sets drawn (the first one is Roll's own choice);
	// duplicates are dropped. Samples is the number of opponent order sets every candidate is
	// played against. Depth is the number of further Movement phases each rollout plays with
	// Roll after the searched one (0: only the Retreat and Adjustment phases that follow it).
	Candidates, Samples, Depth int
	// Reach limits the opponent model to nations with a unit at most Reach graph steps from
	// one of nat's units or centres (with Depth 0 nothing further away can touch them in the
	// searched phase); their other units hold. 0 models every nation.
	Reach int
	// BoardUnits is the number of units on the board that Candidates and Samples are set for.
	// On a fuller board (larger maps) the number of candidate x sample rollouts shrinks with
	// the square of the ratio, because godip's adjudication and the planner grow faster than
	// linearly with the number of units; 0 never scales.
	BoardUnits int
}

// budget returns the candidate and sample counts for a board with units units: Candidates
// and Samples, or, on a board fuller than BoardUnits, about
// Candidates*Samples*(BoardUnits/units)^2 pairs split in the same proportion (at least 3
// candidates and 2 samples).
func (sb *Search) budget(units int) (cands, samples int) {
	if sb.BoardUnits <= 0 || units <= sb.BoardUnits {
		return sb.Candidates, sb.Samples
	}
	pairs := sb.Candidates * sb.Samples * sb.BoardUnits * sb.BoardUnits / (units * units)
	samples = 1
	for (samples+1)*(samples+1)*sb.Candidates <= pairs*sb.Samples {
		samples++ // the integer square root of pairs*Samples/Candidates
	}
	samples = min(sb.Samples, max(2, samples))
	cands = min(sb.Candidates, max(3, pairs/samples))
	return cands, samples
}

var _ bot.Bot = (*Search)(nil)

// The hard level's role parameters.
var (
	// genParams: the normal planner, more noise, and about a third of the units pinned to
	// one of their three best moves.
	genParams = heuristic.Params{Noise: 0.08, Rounds: 6, Pin: 0.3, TopK: 3, Temp: 0.25}
	// oppParams: the normal planner with more noise, so samples spread over the plausible
	// replies.
	oppParams = heuristic.Params{Noise: 0.1, Rounds: 6}
	// rollParams: the normal level.
	rollParams = heuristic.Params{Noise: 0.03, Rounds: 6}
)

// Hard returns the hard-level bot for variant v.
func Hard(v common.Variant) *Search {
	return &Search{
		Level:  "hard",
		Parser: v.Parser,
		Gen:    Planner{P: genParams},
		Opp:    Planner{P: oppParams},
		Roll:   Heuristic{P: rollParams},
		Eval:   Value{SC: 1, Unit: 0.3, Pos: 0.5},
		// Fixed counts for the phone budget (median <= 2 s per Movement decision on classical):
		// median 65 ms per decision on a 2.1 GHz x86 core for classical 1901-1905 (up to
		// 170 ms when the machine was loaded); re-targeting the heuristic's wasted orders
		// instead of holding added about 15-20 % (paired runs on the same machine).
		Candidates: 10,
		Samples:    6,
		Depth:      0,
		Reach:      2,
		BoardUnits: 34,
	}
}

// Name returns the level name.
func (sb *Search) Name() string { return sb.Level }

// Orders returns nat's orders for the current phase.
func (sb *Search) Orders(st *state.State, nat godip.Nation, rng *rand.Rand) []godip.Adjudicator {
	return sb.parse(sb.Tokens(st, nat, rng))
}

// Tokens is Orders as parser token lists, each a path of nat's options tree.
func (sb *Search) Tokens(st *state.State, nat godip.Nation, rng *rand.Rand) [][]string {
	d := NewDecision(st)
	if st.Phase().Type() != godip.Movement {
		return sb.Roll.Tokens(d, st, nat, rng)
	}
	if len(d.Paths(nat)) == 0 {
		return nil
	}

	// Own candidates, duplicates dropped; the first is the fallback's own choice.
	var cands [][][]string
	seen := map[string]bool{}
	add := func(c [][]string) {
		if k := tokensKey(c); !seen[k] {
			seen[k] = true
			cands = append(cands, c)
		}
	}
	nCand, nSamples := sb.budget(len(st.Units()))
	add(sb.Roll.Tokens(d, st, nat, child(rng)))
	for i := 1; i < nCand; i++ {
		add(sb.Gen.Draw(d, nat, child(rng)))
	}
	if len(cands) == 1 {
		return cands[0]
	}

	// Opponent samples and rollout seeds are shared by all candidates (common random
	// numbers), so candidates are compared on the same futures.
	opps := opponents(st, nat, sb.Reach)
	oppOrders := make([][]godip.Adjudicator, nSamples)
	seeds := make([]int64, nSamples)
	for k := range oppOrders {
		for _, n := range opps {
			oppOrders[k] = append(oppOrders[k], sb.parse(sb.Opp.Draw(d, n, child(rng)))...)
		}
		seeds[k] = rng.Int63()
	}

	best, bestScore := 0, 0.0
	for ci, c := range cands {
		mine := sb.parse(c)
		total := 0.0
		for k := range oppOrders {
			total += sb.rollout(d, nat, mine, oppOrders[k], seeds[k])
		}
		if ci == 0 || total > bestScore {
			best, bestScore = ci, total
		}
	}
	return cands[best]
}

// rollout plays the searched phase with mine and opp, then follows with Roll for every nation
// until Depth more Movement phases are done and the phase is Movement again (or an
// Adjustment phase follows the last one), and scores the position for nat.
func (sb *Search) rollout(d *Decision, nat godip.Nation, mine, opp []godip.Adjudicator, seed int64) float64 {
	rng := rand.New(rand.NewSource(seed))
	s := sb.copyState(d.S)
	all := map[godip.Province]godip.Adjudicator{}
	for _, o := range opp {
		all[o.Targets()[0]] = o
	}
	for _, o := range mine {
		all[o.Targets()[0]] = o
	}
	s.SetOrders(all)
	if err := s.Next(); err != nil {
		return 0
	}
	moves := 0
	for step := 0; step < 4*(sb.Depth+1); step++ {
		typ := s.Phase().Type()
		if typ == godip.Adjustment && moves >= sb.Depth {
			break // the evaluator counts the adjustment balance
		}
		if typ == godip.Movement {
			if moves >= sb.Depth {
				break
			}
			moves++
		}
		all := map[godip.Province]godip.Adjudicator{}
		for _, n := range actingNations(s) {
			for _, o := range sb.parse(sb.Roll.Tokens(d, s, n, rng)) {
				all[o.Targets()[0]] = o
			}
		}
		clear(s.ForceDisbands())
		s.SetOrders(all)
		if err := s.Next(); err != nil {
			return 0
		}
	}
	return sb.Eval.Score(d, s, nat)
}

// copyState copies the position of s into a blank state of the variant.
func (sb *Search) copyState(s *state.State) *state.State {
	units, scs, dis, dislodgers, bounces, _ := s.Dump()
	u2 := make(map[godip.Province]godip.Unit, len(units))
	for k, v := range units {
		u2[k] = v
	}
	sc2 := make(map[godip.Province]godip.Nation, len(scs))
	for k, v := range scs {
		sc2[k] = v
	}
	d2 := make(map[godip.Province]godip.Unit, len(dis))
	for k, v := range dis {
		d2[k] = v
	}
	dl2 := make(map[godip.Province]godip.Province, len(dislodgers))
	for k, v := range dislodgers {
		dl2[k] = v
	}
	b2 := make(map[godip.Province]map[godip.Province]bool, len(bounces))
	for k, m := range bounces {
		mm := make(map[godip.Province]bool, len(m))
		for k2, v := range m {
			mm[k2] = v
		}
		b2[k] = mm
	}
	var c *state.State
	if sb.Blank != nil {
		c = sb.Blank(s.Phase())
	} else {
		c = state.New(s.Graph(), s.Phase(), classical.BackupRule, s.Flags(), nil)
	}
	return c.Load(u2, sc2, d2, dl2, b2, map[godip.Province]godip.Adjudicator{})
}

func (sb *Search) parse(tokens [][]string) []godip.Adjudicator {
	var res []godip.Adjudicator
	for _, t := range tokens {
		if o, err := sb.Parser.Parse(t); err == nil && o != nil {
			res = append(res, o)
		}
	}
	return res
}

// child derives an independent generator from rng (one draw).
func child(rng *rand.Rand) *rand.Rand { return rand.New(rand.NewSource(rng.Int63())) }

// tokensKey identifies an order set regardless of order.
func tokensKey(c [][]string) string {
	ks := make([]string, len(c))
	for i, t := range c {
		ks[i] = strings.Join(t, " ")
	}
	sort.Strings(ks)
	return strings.Join(ks, ";")
}

// opponents lists, sorted, the nations other than nat with a unit on the board, limited to
// those with a unit at most reach graph steps from one of nat's units or centres (reach > 0).
func opponents(s *state.State, nat godip.Nation, reach int) []godip.Nation {
	near := map[godip.Province]bool{}
	if reach > 0 {
		g := s.Graph()
		var frontier []godip.Province
		mark := func(p godip.Province) {
			if b := p.Super(); !near[b] {
				near[b] = true
				frontier = append(frontier, b)
			}
		}
		for p, u := range s.Units() {
			if u.Nation == nat {
				mark(p)
			}
		}
		for p, n := range s.SupplyCenters() {
			if n == nat {
				mark(p)
			}
		}
		for step := 0; step < reach; step++ {
			cur := frontier
			frontier = nil
			for _, b := range cur {
				for _, node := range append([]godip.Province{b}, g.Coasts(b)...) {
					for q := range g.Edges(node, false) {
						mark(q)
					}
				}
			}
		}
	}
	set := map[godip.Nation]bool{}
	for p, u := range s.Units() {
		if u.Nation != nat && (reach <= 0 || near[p.Super()]) {
			set[u.Nation] = true
		}
	}
	return sortedNations(set)
}

// actingNations lists the nations that may have orders in the current phase of s, sorted:
// owners of units (Movement), of dislodged units (Retreat), or with a non-zero adjustment
// balance (Adjustment).
func actingNations(s *state.State) []godip.Nation {
	set := map[godip.Nation]bool{}
	switch s.Phase().Type() {
	case godip.Movement:
		for _, u := range s.Units() {
			set[u.Nation] = true
		}
	case godip.Retreat:
		for _, u := range s.Dislodgeds() {
			set[u.Nation] = true
		}
	case godip.Adjustment:
		cand := map[godip.Nation]bool{}
		for _, u := range s.Units() {
			cand[u.Nation] = true
		}
		for _, n := range s.SupplyCenters() {
			cand[n] = true
		}
		for _, n := range sortedNations(cand) {
			if n != godip.Neutral && n != "" && bot.AdjustmentBalance(s, n) != 0 {
				set[n] = true
			}
		}
	}
	return sortedNations(set)
}

func sortedNations(set map[godip.Nation]bool) []godip.Nation {
	res := make([]godip.Nation, 0, len(set))
	for n := range set {
		res = append(res, n)
	}
	sort.Slice(res, func(i, j int) bool { return res[i] < res[j] })
	return res
}
