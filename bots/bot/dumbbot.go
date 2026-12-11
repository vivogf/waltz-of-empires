package bot

import (
	"math/rand"
	"sort"
	"time"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
	"github.com/zond/godip/state"
)

// Constants from David Norman's DumbBot, as in diplomacy/research dumbbot_ruleset.py (MIT).
const (
	proximityDepths              = 10
	sizeSquareCoef               = 1.
	sizeCoef                     = 4.
	sizeConst                    = 16.
	springProximityAttackWeight  = 700.
	fallProximityAttackWeight    = 600.
	springProximityDefenseWeight = 300.
	fallProximityDefenseWeight   = 400.
	strengthWeight               = 1000.
	competitionWeight            = 1000.
	buildDefenseWeight           = 1000.
	removeDefenseWeight          = 1000.
	alternativeDiffModifier      = 5.
	playAlternative              = 0.5
)

var (
	springProximityWeights = []float64{100, 1000, 30, 10, 6, 5, 4, 3, 2, 1}
	fallProximityWeights   = []float64{1000, 100, 30, 10, 6, 5, 4, 3, 2, 1}
	// Build and remove weights are the same list as fall in the reference.
	winterProximityWeights = fallProximityWeights
)

var fixedTime = time.Unix(0, 0)

// DumbBot is a Go port of DumbBot on godip. Differences from the Python reference:
//   - unowned SCs count as one more power ("UNO", as in DAIDE), so neutral centres have an attack value;
//   - a unit only weighs destinations of its own type (Python mixes A/F values on coastal provinces);
//   - retreats skip destinations godip rejects (attacker's origin, bounces).
type DumbBot struct {
	m *mapInfo
}

func NewDumbBot(g godip.Graph) *DumbBot { return &DumbBot{m: newMapInfo(g)} }

func (*DumbBot) Name() string { return "dumbbot" }

// Eval is DumbBot's board evaluation for one nation: deterministic, so search can reuse it
// for many random samples, like caching a groupby result and sampling rows from it.
type Eval struct {
	Value []float64 // per unit position
	comp  map[godip.Province]int
}

func (b *DumbBot) Orders(s *state.State, nat godip.Nation, rng *rand.Rand) []godip.Adjudicator {
	return b.Sample(s, nat, b.Evaluate(s, nat), rng)
}

func season(s *state.State) byte {
	ph := s.Phase()
	if ph.Type() == godip.Adjustment {
		return 'W'
	}
	if ph.Season() == godip.Spring {
		return 'S'
	}
	return 'F'
}

func (b *DumbBot) Evaluate(s *state.State, nat godip.Nation) *Eval {
	m := b.m
	sea := season(s)
	attW, defW := springProximityAttackWeight, springProximityDefenseWeight
	if sea == 'F' {
		attW, defW = fallProximityAttackWeight, fallProximityDefenseWeight
	}

	// Power sizes: a*n^2 + b*n + c over SC counts; "" is the unowned pseudo-power.
	counts := map[godip.Nation]int{}
	scOwner := map[godip.Province]godip.Nation{}
	for _, p := range m.provs {
		if m.sc[p] {
			o, _, ok := s.SupplyCenter(p)
			if !ok {
				o = ""
			}
			scOwner[p] = o
			counts[o]++
		}
	}
	size := func(n godip.Nation) float64 {
		c := float64(counts[n])
		return sizeSquareCoef*c*c + sizeCoef*c + sizeConst
	}

	// Units on board, by unit-position index and owner.
	units := s.Units()
	owner := make([]godip.Nation, len(m.units))
	present := make([]bool, len(m.units))
	for loc, u := range units {
		if i, ok := m.unitIdx[unitLoc{u.Type, loc}]; ok {
			present[i] = true
			owner[i] = u.Nation
		}
	}

	attack := map[godip.Province]float64{}
	defense := map[godip.Province]float64{}
	strength := map[godip.Province]int{}
	comp := map[godip.Province]int{}
	for _, p := range m.provs {
		perPower := map[godip.Nation]int{}
		for _, j := range m.canReach[p] {
			if present[j] {
				perPower[owner[j]]++
			}
		}
		for n, c := range perPower {
			if n == nat {
				strength[p] = c
			} else if c > comp[p] {
				comp[p] = c
			}
		}
		if !m.sc[p] {
			continue
		}
		if o := scOwner[p]; o != nat {
			attack[p] = size(o)
		} else {
			largest := 0.
			for n := range perPower {
				if n != nat && size(n) > largest {
					largest = size(n)
				}
			}
			defense[p] = largest
		}
	}

	// Proximity maps: value spreads to neighbours, (self + sum of neighbours) / 5 per step.
	prox := make([][]float64, proximityDepths)
	prox[0] = make([]float64, len(m.units))
	for i, u := range m.units {
		p := u.Loc.Super()
		prox[0][i] = attack[p]*attW + defense[p]*defW
	}
	for d := 1; d < proximityDepths; d++ {
		prev, cur := prox[d-1], make([]float64, len(m.units))
		for i := range m.units {
			self := 0.
			for _, j := range m.same[i] {
				if prev[j] > self {
					self = prev[j]
				}
			}
			other := 0.
			for _, j := range m.contrib[i] {
				other += prev[j]
			}
			cur[i] = (self + other) / 5
		}
		prox[d] = cur
	}

	weights := springProximityWeights
	if sea != 'S' {
		weights = fallProximityWeights
	}
	if sea == 'W' {
		weights = winterProximityWeights
	}
	value := make([]float64, len(m.units))
	for i, u := range m.units {
		p := u.Loc.Super()
		for d := 0; d < proximityDepths; d++ {
			value[i] += weights[d] * prox[d][i]
		}
		if sea == 'W' {
			// Build and remove defense weights are equal in the reference.
			value[i] += buildDefenseWeight * defense[p]
		} else {
			value[i] += strengthWeight*float64(strength[p]) - competitionWeight*float64(comp[p])
		}
	}
	return &Eval{Value: value, comp: comp}
}

// nextItem walks a sorted list and moves on to the next item with some chance
// when its value is close (python get_next_item).
func nextItem(sorted []int, value []float64, rng *rand.Rand) int {
	ix := 0
	for ix+1 < len(sorted) {
		cur, nxt := value[sorted[ix]], value[sorted[ix+1]]
		chance := 0.
		if cur != 0 {
			d := cur - nxt
			if d < 0 {
				d = -d
			}
			chance = d * alternativeDiffModifier / cur
		}
		if r := rng.Float64(); playAlternative > r && r >= chance {
			ix++
			continue
		}
		break
	}
	return ix
}

func sortByValue(idx []int, value []float64, desc bool) {
	sort.SliceStable(idx, func(a, b int) bool {
		if desc {
			return value[idx[a]] > value[idx[b]]
		}
		return value[idx[a]] < value[idx[b]]
	})
}

func removeAt(s []int, i int) []int { return append(s[:i:i], s[i+1:]...) }

// myUnits returns this nation's unit-position indices in a stable order.
func (b *DumbBot) myUnits(units map[godip.Province]godip.Unit, nat godip.Nation) []int {
	var res []int
	for loc, u := range units {
		if u.Nation == nat {
			res = append(res, b.m.unitIdx[unitLoc{u.Type, loc}])
		}
	}
	sort.Ints(res)
	return res
}

func (b *DumbBot) Sample(s *state.State, nat godip.Nation, e *Eval, rng *rand.Rand) []godip.Adjudicator {
	switch s.Phase().Type() {
	case godip.Movement:
		return b.movement(s, nat, e, rng)
	case godip.Retreat:
		return b.retreat(s, nat, e, rng)
	default:
		return b.adjust(s, nat, e, rng)
	}
}

type mvOrder struct {
	kind     byte // 'H' hold, 'M' move, 'S' support hold, 'T' support move
	dest     godip.Province
	target   int // supported unit idx
	targetTo godip.Province
}

func (b *DumbBot) movement(s *state.State, nat godip.Nation, e *Eval, rng *rand.Rand) []godip.Adjudicator {
	m, value := b.m, e.Value
	mine := b.myUnits(s.Units(), nat)
	if len(mine) == 0 {
		return nil
	}
	byProv := map[godip.Province]int{}
	for _, i := range mine {
		byProv[m.units[i].Loc.Super()] = i
	}
	queue := append([]int(nil), mine...)
	rng.Shuffle(len(queue), func(i, j int) { queue[i], queue[j] = queue[j], queue[i] })

	moving := map[int]godip.Province{}   // unit -> dest loc
	movingTo := map[godip.Province]int{} // dest super -> unit
	deps := map[godip.Province]map[godip.Province]bool{}
	ords := map[int]mvOrder{}

	for len(queue) > 0 {
		cur := queue[0]
		queue = queue[1:]
		curProv := m.units[cur].Loc.Super()
		var dests []int
		for _, j := range m.moves[cur] {
			if !deps[curProv][m.units[j].Loc.Super()] {
				dests = append(dests, j)
			}
		}
		dests = append(dests, cur)
		sortByValue(dests, value, true)

		for {
			k := nextItem(dests, value, rng)
			sel := dests[k]
			selProv := m.units[sel].Loc.Super()
			if sel == cur {
				ords[cur] = mvOrder{kind: 'H'}
				break
			}
			okay, toMove := true, true
			// Case 1: one of our units sits at the destination.
			if occ, has := byProv[selProv]; has {
				if _, ordered := ords[occ]; !ordered {
					for qi, q := range queue {
						if q == occ {
							queue = append(queue[:qi+1], append([]int{cur}, queue[qi+1:]...)...)
							break
						}
					}
					toMove = false
					if deps[selProv] == nil {
						deps[selProv] = map[godip.Province]bool{}
					}
					deps[selProv][curProv] = true
				} else if _, mv := moving[occ]; !mv {
					if e.comp[selProv] > 1 {
						ords[cur] = mvOrder{kind: 'S', target: occ}
						toMove = false
					} else {
						okay = false
						dests = removeAt(dests, k)
					}
				}
			}
			// Case 2: one of our units already moves there.
			if okay {
				if mover, has := movingTo[selProv]; has {
					if e.comp[selProv] > 0 {
						ords[cur] = mvOrder{kind: 'T', target: mover, targetTo: moving[mover]}
						toMove = false
					} else {
						okay = false
						dests = removeAt(dests, k)
					}
				}
			}
			if okay && toMove {
				ords[cur] = mvOrder{kind: 'M', dest: m.units[sel].Loc}
				moving[cur] = m.units[sel].Loc
				if _, has := movingTo[selProv]; !has {
					movingTo[selProv] = cur
				}
			}
			if okay {
				break
			}
		}
	}

	// Wasted holds: turn a hold into a support where one helps.
	for _, h := range mine {
		if ords[h].kind != 'H' {
			continue
		}
		best, other := 0., -1
		var otherTo godip.Province
		for _, d := range m.moves[h] {
			dl := m.units[d].Loc
			dp := dl.Super()
			if mover, has := movingTo[dp]; has && e.comp[dp] > 0 && value[mover] > best {
				best, other, otherTo = value[mover], mover, moving[mover]
			}
			if occ, has := byProv[dp]; has && dl == dp {
				if _, mv := moving[occ]; !mv && e.comp[dp] > 1 && value[occ] > best {
					best, other, otherTo = value[occ], occ, ""
				}
			}
		}
		if other >= 0 {
			if otherTo == "" {
				ords[h] = mvOrder{kind: 'S', target: other}
			} else {
				ords[h] = mvOrder{kind: 'T', target: other, targetTo: otherTo}
			}
		}
	}

	res := make([]godip.Adjudicator, 0, len(mine))
	for _, i := range mine {
		loc := m.units[i].Loc
		o := ords[i]
		switch o.kind {
		case 'M':
			res = append(res, orders.Move(loc, o.dest))
		case 'S':
			res = append(res, orders.SupportHold(loc, m.units[o.target].Loc))
		case 'T':
			res = append(res, orders.SupportMove(loc, m.units[o.target].Loc, o.targetTo))
		default:
			res = append(res, orders.Hold(loc))
		}
	}
	return res
}

func (b *DumbBot) retreat(s *state.State, nat godip.Nation, e *Eval, rng *rand.Rand) []godip.Adjudicator {
	m, value := b.m, e.Value
	dis := b.myUnits(s.Dislodgeds(), nat)
	rng.Shuffle(len(dis), func(i, j int) { dis[i], dis[j] = dis[j], dis[i] })
	taken := map[godip.Province]bool{}
	var res []godip.Adjudicator
	for _, cur := range dis {
		loc := m.units[cur].Loc
		dests := append([]int(nil), m.moves[cur]...)
		sortByValue(dests, value, true)
		for {
			if len(dests) == 0 {
				res = append(res, orders.Disband(loc, fixedTime))
				break
			}
			k := nextItem(dests, value, rng)
			dl := m.units[dests[k]].Loc
			dp := dl.Super()
			occupied := false
			for _, c := range m.coasts[dp] {
				if _, _, ok := s.Unit(c); ok {
					occupied = true
				}
			}
			o := orders.Move(loc, dl)
			if taken[dp] || occupied {
				dests = removeAt(dests, k)
				continue
			}
			if _, err := o.Validate(s); err != nil {
				dests = removeAt(dests, k)
				continue
			}
			taken[dp] = true
			res = append(res, o)
			break
		}
	}
	return res
}

func (b *DumbBot) adjust(s *state.State, nat godip.Nation, e *Eval, rng *rand.Rand) []godip.Adjudicator {
	m, value := b.m, e.Value
	_, _, balance := orders.AdjustmentStatus(s, nat)
	var res []godip.Adjudicator
	if balance >= 0 {
		var open []godip.Province
		for _, h := range m.homeSCs[nat] {
			if o, _, ok := s.SupplyCenter(h); !ok || o != nat {
				continue
			}
			empty := true
			for _, c := range m.coasts[h] {
				if _, _, ok := s.Unit(c); ok {
					empty = false
				}
			}
			if empty {
				open = append(open, h)
			}
		}
		n := balance
		if len(open) < n {
			n = len(open)
		}
		var cands []int
		for _, h := range open {
			for _, c := range m.coasts[h] {
				for _, t := range []godip.UnitType{godip.Army, godip.Fleet} {
					if i, ok := m.unitIdx[unitLoc{t, c}]; ok {
						cands = append(cands, i)
					}
				}
			}
		}
		sortByValue(cands, value, true)
		for len(res) < n && len(cands) > 0 {
			sel := cands[nextItem(cands, value, rng)]
			u := m.units[sel]
			res = append(res, orders.Build(u.Loc, u.Type, fixedTime))
			var rest []int
			for _, c := range cands {
				if m.units[c].Loc.Super() != u.Loc.Super() {
					rest = append(rest, c)
				}
			}
			cands = rest
		}
		return res
	}
	cands := b.myUnits(s.Units(), nat)
	sortByValue(cands, value, false)
	for k := 0; k < -balance && len(cands) > 0; k++ {
		i := nextItem(cands, value, rng)
		res = append(res, orders.Disband(m.units[cands[i]].Loc, fixedTime))
		cands = removeAt(cands, i)
	}
	return res
}
