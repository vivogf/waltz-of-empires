// Package heuristic is the product bot behind the "easy" and "normal" levels, and the planner
// and value model the "hard" search bot (core/bot/search) is built on. It is graph-generic: it
// reads only the godip graph, the state and the legal Options tree, so it plays any variant
// and every phase type.
//
// The model, in short:
//   - every supply centre gets a target weight for the bot's nation (neutral and enemy
//     centres to take, own centres to keep when they are threatened);
//   - a unit's positional value at a node is the sum of those weights decayed by the
//     unit-type distance to each centre, plus an immediate bonus for standing on a centre it
//     does not own;
//   - movement orders are planned by hill climbing over whole order sets with an expected
//     value model (move success from strength vs. the resistance in the target province,
//     supports that may be cut, convoy chains, own-unit conflicts and the risk of leaving an
//     own centre empty);
//   - retreats take the best free province, builds the best home centres and unit types,
//     disbands remove the least useful units.
//
// Randomness comes only from the rng passed to Orders (seeded per decision by the caller):
// "normal" uses a small noise (0.03 against values of about 0.3 to 2: it picks among
// near-equal order sets, which changes roughly a third of Movement decisions between
// seeds), "easy" a large one plus a few random unit orders. All arithmetic is
// architecture-independent (arith.go).
package heuristic

import (
	"math"
	"math/rand"
	"sort"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
	"github.com/zond/godip/state"

	"greatpowers/core/bot"
)

// Params tunes the bot. The zero value is not useful; use Easy, Normal or Level.
type Params struct {
	// Noise is the standard deviation of the noise added to every positional value.
	Noise float64
	// Blunder is the probability that a unit gets a random hold or move order that the
	// planner may not change.
	Blunder float64
	// Rounds is the number of improvement rounds of the movement planner.
	Rounds int
	// Pin is the probability that the movement planner pins a unit to one of its TopK best
	// orders among hold and direct moves, drawn with a softmax of temperature Temp over the
	// value gain of each order; a drawn hold leaves the unit free. The search draws diverse
	// candidate order sets with it. Pin 0 (easy, normal) draws nothing.
	Pin  float64
	TopK int
	Temp float64
}

// Bot is the heuristic bot.
type Bot struct {
	Parser orders.Parser
	Level  string
	P      Params
}

var _ bot.Bot = Bot{}

// Easy is the heuristic with large seeded noise and some random orders.
func Easy(p orders.Parser) Bot {
	return Bot{Parser: p, Level: "easy", P: Params{Noise: 0.45, Blunder: 0.15, Rounds: 3}}
}

// Normal is the heuristic with a small noise that picks among near-equal order sets, so
// games vary by seed (about a third of Movement decisions differ between two seeds).
func Normal(p orders.Parser) Bot {
	return Bot{Parser: p, Level: "normal", P: Params{Noise: 0.03, Rounds: 6}}
}

// Name returns the level name.
func (b Bot) Name() string { return b.Level }

// Weights of the value model.
const (
	posWeight     = 0.35 // weight of the decayed sum of SC weights
	decay         = 0.5  // value decay per full step (applied by halfPow)
	neutralWeight = 1.0
	enemyWeight   = 0.8
	ownWeight     = 0.1  // base pull of an own centre
	ownThreatPull = 0.6  // extra pull of an own centre per unit of threat
	captureFall   = 1.0  // standing on a foreign SC when the phase decides ownership
	captureSpring = 0.4  // standing on a foreign SC one movement earlier
	defendFall    = 1.1  // losing an own SC in a phase that decides ownership
	defendSpring  = 0.45 // ... earlier in the year
	unitLoss      = 0.6  // value lost when a unit is dislodged
	cutSupport    = 0.6  // effective strength of a support that an enemy can cut
	// occupiedThreat scales the threat to an own centre that an own unit stands on.
	occupiedThreat = 0.6
)

// Orders returns one order per unit (Movement), per dislodged unit (Retreat), or the
// builds/disbands of the balance (Adjustment). Every order is a path of the Options tree.
func (b Bot) Orders(s *state.State, nat godip.Nation, rng *rand.Rand) []godip.Adjudicator {
	var res []godip.Adjudicator
	for _, tokens := range b.Tokens(s, nat, rng) {
		o, err := b.Parser.Parse(tokens)
		if err != nil || o == nil {
			continue
		}
		res = append(res, o)
	}
	return res
}

// Tokens is Orders as parser token lists [src, type, args...], each one a path of
// bot.OptionPaths(s.Phase().Options(s, nat)).
func (b Bot) Tokens(s *state.State, nat godip.Nation, rng *rand.Rand) [][]string {
	paths := bot.OptionPaths(s.Phase().Options(s, nat))
	if len(paths) == 0 {
		return nil
	}
	return NewModel(s.Graph()).Plan(s, nat, paths, b.P, rng)
}

// Model is the part of the bot that depends only on the variant graph (indices and distance
// tables). A search that plans many times on one graph builds it once; a Model holds no game
// state and is read-only after NewModel.
type Model struct {
	t *topology
}

// NewModel derives the graph tables of g.
func NewModel(g godip.Graph) *Model { return &Model{t: newTopology(g)} }

// Plan is Bot.Tokens with a prepared model, the nation's option paths
// (bot.OptionPaths(s.Phase().Options(s, nat))) and the parameters p. The state must be on a
// graph with the same provinces as the model's.
func (m *Model) Plan(s *state.State, nat godip.Nation, paths [][]string, p Params, rng *rand.Rand) [][]string {
	if len(paths) == 0 {
		return nil
	}
	w := newWorld(m.t, s, nat, p, rng)
	switch s.Phase().Type() {
	case godip.Movement:
		return w.planMovement(paths)
	case godip.Retreat:
		return w.planRetreats(paths)
	case godip.Adjustment:
		return w.planAdjustment(paths, bot.AdjustmentBalance(s, nat))
	}
	return nil
}

// unitAt is a unit on the board as the planner sees it.
type unitAt struct {
	node   int
	nation godip.Nation
	typ    godip.UnitType
}

// world is everything the bot derives from the state for one decision.
type world struct {
	s    *state.State
	t    *topology
	me   godip.Nation
	p    Params
	rng  *rand.Rand
	fall bool // this movement phase decides SC ownership (any season but Spring)

	units   map[int]unitAt // base -> unit (units on the board)
	owner   map[int]godip.Nation
	isSC    map[int]bool
	sameAdj map[int]map[godip.Nation]int // base -> nation -> its units able to move there
	maxAdj  map[int]int                  // base -> max over foreign nations of sameAdj
	totAdj  map[int]int                  // base -> foreign units able to move there
	foeAdj  map[int][]int                // base -> bases of foreign units able to move there
	threat  map[int]float64              // own SC base -> probability it is attacked/kept
	posA    []float64                    // army positional value per base node
	posF    []float64                    // fleet positional value per node
}

func newWorld(t *topology, s *state.State, me godip.Nation, p Params, rng *rand.Rand) *world {
	w := &world{
		s: s, t: t, me: me, p: p, rng: rng,
		fall:  s.Phase().Season() != godip.Spring,
		units: map[int]unitAt{}, owner: map[int]godip.Nation{}, isSC: map[int]bool{},
		sameAdj: map[int]map[godip.Nation]int{}, maxAdj: map[int]int{}, totAdj: map[int]int{},
		foeAdj: map[int][]int{}, threat: map[int]float64{},
	}
	for prov, u := range s.Units() {
		if i, ok := t.idx[prov]; ok {
			w.units[t.base[i]] = unitAt{node: i, nation: u.Nation, typ: u.Type}
		}
	}
	for _, q := range t.scs {
		w.isSC[q] = true
	}
	for prov, n := range s.SupplyCenters() {
		if i, ok := t.idx[prov.Super()]; ok && n != godip.Neutral {
			w.owner[i] = n
		}
	}
	for _, b := range sortedKeysInt(w.units) {
		u := w.units[b]
		if u.nation == me {
			continue
		}
		for _, c := range t.reach(u.typ, u.node) {
			if w.sameAdj[c] == nil {
				w.sameAdj[c] = map[godip.Nation]int{}
			}
			w.sameAdj[c][u.nation]++
			if w.sameAdj[c][u.nation] > w.maxAdj[c] {
				w.maxAdj[c] = w.sameAdj[c][u.nation]
			}
			w.totAdj[c]++
			w.foeAdj[c] = append(w.foeAdj[c], b)
		}
	}
	for _, q := range t.scs {
		if w.owner[q] != me {
			continue
		}
		if u, ok := w.units[q]; ok && u.nation != me {
			w.threat[q] = 0.95
		} else if n := w.totAdj[q]; n > 0 {
			w.threat[q] = math.Min(0.9, float64(0.45*float64(n)))
			if ok && u.nation == me {
				// Enemies see our unit there; an attack on it only pays if they expect it to
				// leave, so an occupied centre is less likely to be entered than an empty one.
				w.threat[q] = float64(w.threat[q] * occupiedThreat)
			}
		}
	}
	w.computePositions()
	return w
}

func sortedKeysInt[V any](m map[int]V) []int {
	res := make([]int, 0, len(m))
	for k := range m {
		res = append(res, k)
	}
	sort.Ints(res)
	return res
}

// scWeight is how much the bot wants SC q.
func (w *world) scWeight(q int) float64 {
	switch o := w.owner[q]; {
	case o == w.me:
		return ownWeight + float64(ownThreatPull*w.threat[q])
	case o == "":
		return neutralWeight
	default:
		return enemyWeight
	}
}

func (w *world) computePositions() {
	t := w.t
	pow := make([]float64, maxDist+1)
	for d := range pow {
		pow[d] = halfPow(d) // decay^(d/2) with decay = 0.5
	}
	w.posA = make([]float64, len(t.nodes))
	w.posF = make([]float64, len(t.nodes))
	for k, q := range t.scs {
		wq := w.scWeight(q)
		for i := range t.nodes {
			if d := t.distA[k][i]; d > 0 && d <= maxDist {
				w.posA[i] += float64(wq * pow[d])
			}
			if d := t.distF[k][i]; d > 0 && d <= maxDist {
				w.posF[i] += float64(wq * pow[d])
			}
		}
	}
}

// value is the worth of a unit of type typ ending the phase at node n (before noise).
func (w *world) value(typ godip.UnitType, n int) float64 {
	pos := w.posF[n]
	if typ == godip.Army {
		pos = w.posA[w.t.base[n]]
	}
	v := float64(posWeight * pos)
	b := w.t.base[n]
	if w.isSC[b] && w.owner[b] != w.me {
		c := captureSpring
		if w.fall {
			c = captureFall
		}
		if w.owner[b] != "" {
			c *= enemyWeight
		}
		v += c
	}
	return v
}

// noisy adds the level's noise to a value. Draws happen in a fixed order, so the result
// depends only on the rng seed.
func (w *world) noisy(v float64) float64 {
	if w.p.Noise == 0 {
		return v
	}
	return v + float64(w.p.Noise*normal(w.rng))
}

func (w *world) defendWeight() float64 {
	if w.fall {
		return defendFall
	}
	return defendSpring
}

// resist is the expected resistance a move into base d meets (not counting own units).
func (w *world) resist(d int) float64 {
	if u, ok := w.units[d]; ok && u.nation != w.me {
		return 1 + float64(0.5*float64(w.sameAdj[d][u.nation]))
	}
	return 0.45 * float64(w.maxAdj[d])
}

// successProb maps attack strength vs resistance to a probability.
func successProb(strength, resist float64) float64 {
	if resist <= 0 {
		return 1
	}
	return 1 / (1 + exp(float64(-3*(strength-resist-0.5))))
}

// dislodgeProb is the chance that a unit holding at base b with strength h is dislodged.
func (w *world) dislodgeProb(b int, h float64) float64 {
	a := float64(w.maxAdj[b])
	if a <= h {
		return 0
	}
	return math.Min(0.7, float64(0.3*(a-h)))
}

// supportEff is the expected strength a support from base sb adds to an attack on base dst
// (or a hold when dst < 0): an enemy that can enter sb may cut it, except the unit being
// attacked by that support.
func (w *world) supportEff(sb, dst int) float64 {
	for _, f := range w.foeAdj[sb] {
		if f != dst {
			return cutSupport
		}
	}
	return 1
}

// Position values the position s for nat with the bot's value model and no noise: the sum of
// the positional values of nat's units, minus the expected loss of every threatened own
// centre that no own unit stands on. It counts neither centres nor units; the search's
// evaluator adds those.
func (m *Model) Position(s *state.State, nat godip.Nation) float64 {
	w := newWorld(m.t, s, nat, Params{}, nil)
	total := 0.0
	for _, b := range sortedKeysInt(w.units) {
		if u := w.units[b]; u.nation == nat {
			total += w.value(u.typ, u.node)
		}
	}
	dw := w.defendWeight()
	for _, q := range w.t.scs {
		if u, ok := w.units[q]; ok && u.nation == nat {
			continue
		}
		total -= float64(w.threat[q] * dw)
	}
	return total
}
