package heuristic

import (
	"math"
	"sort"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
)

// Kinds of movement candidates.
const (
	kindHold = iota
	kindMove
	kindSupport // supports a move (supDst >= 0) or a hold (supDst < 0)
	kindConvoy
)

// cand is one legal order of a unit.
type cand struct {
	kind   int
	tokens []string
	dst    int // move: target base
	dstVal float64
	sup    int // support/convoy: base of the supported/convoyed own unit
	supDst int // support move/convoy: target base; support hold: -1
	convoy bool
}

// punit is one own unit in the plan.
type punit struct {
	node, base int
	typ        godip.UnitType
	stayVal    float64
	cands      []cand
	frozen     bool // the planner may not change the order (easy blunder or search pin)
	pinned     bool // frozen by pin, so dropWasted may still drop it
}

type planner struct {
	w     *world
	units []punit
	byB   map[int]int // base -> index in units
}

// planMovement picks one order per own unit.
func (w *world) planMovement(paths [][]string) [][]string {
	pl := &planner{w: w, byB: map[int]int{}}
	t := w.t
	bySrc := map[int][][]string{}
	var srcs []int
	for _, tok := range paths {
		i, ok := t.idx[godip.Province(tok[0])]
		if !ok {
			continue
		}
		if _, seen := bySrc[i]; !seen {
			srcs = append(srcs, i)
		}
		bySrc[i] = append(bySrc[i], tok)
	}
	for _, n := range srcs {
		u, ok := w.units[t.base[n]]
		if !ok || u.nation != w.me {
			continue
		}
		pu := punit{node: u.node, base: t.base[n], typ: u.typ}
		pu.stayVal = w.noisy(w.value(u.typ, u.node))
		var hold *cand
		for _, tok := range bySrc[n] {
			c, ok := w.parseCand(tok)
			if !ok {
				continue
			}
			if c.kind == kindHold {
				if hold == nil {
					cc := c
					hold = &cc
				}
				continue
			}
			pu.cands = append(pu.cands, c)
		}
		if hold == nil {
			continue
		}
		// Own-unit filter: supports and convoys only for own units.
		kept := []cand{*hold}
		for _, c := range pu.cands {
			if c.kind == kindSupport || c.kind == kindConvoy {
				if su, ok := w.units[c.sup]; !ok || su.nation != w.me {
					continue
				}
			}
			if c.kind == kindMove {
				c.dstVal = w.noisy(w.value(u.typ, w.t.idx[godip.Province(c.tokens[2])]))
			}
			kept = append(kept, c)
		}
		pu.cands = kept
		pl.byB[pu.base] = len(pl.units)
		pl.units = append(pl.units, pu)
	}
	plan := make([]int, len(pl.units))
	if w.p.Blunder > 0 {
		for i := range pl.units {
			if w.rng.Float64() >= w.p.Blunder {
				continue
			}
			var simple []int
			for k, c := range pl.units[i].cands {
				if c.kind == kindHold || c.kind == kindMove {
					simple = append(simple, k)
				}
			}
			plan[i] = simple[w.rng.Intn(len(simple))]
			pl.units[i].frozen = true
		}
	}
	if w.p.Pin > 0 {
		pl.pin(plan)
	}
	pl.improve(plan)
	pl.dropWasted(plan)
	res := make([][]string, len(pl.units))
	for i, u := range pl.units {
		res[i] = u.cands[plan[i]].tokens
	}
	return res
}

// pin draws, for each free unit with probability Pin, one of its TopK best orders among hold
// and direct moves, weighted by a softmax over Temp of the expected value gain of a lone
// move. A drawn move is pinned (the planner keeps it and plans the other units around it);
// a drawn hold leaves the unit free.
func (pl *planner) pin(plan []int) {
	w := pl.w
	type opt struct {
		k    int
		gain float64
	}
	for i := range pl.units {
		u := &pl.units[i]
		if u.frozen || w.rng.Float64() >= w.p.Pin {
			continue
		}
		var opts []opt
		for k, c := range u.cands {
			switch {
			case c.kind == kindHold:
				opts = append(opts, opt{k, 0})
			case c.kind == kindMove && !w.isConvoyMove(*u, c):
				p := successProb(1, w.resist(c.dst))
				opts = append(opts, opt{k, float64(p * (c.dstVal - u.stayVal))})
			}
		}
		sort.SliceStable(opts, func(a, b int) bool { return opts[a].gain > opts[b].gain })
		if len(opts) > w.p.TopK {
			opts = opts[:w.p.TopK]
		}
		weights := make([]float64, len(opts))
		sum := 0.0
		for j, o := range opts {
			weights[j] = exp((o.gain - opts[0].gain) / w.p.Temp)
			sum += weights[j]
		}
		r := float64(w.rng.Float64() * sum)
		pick := len(opts) - 1
		for j := range opts {
			if r < weights[j] {
				pick = j
				break
			}
			r -= weights[j]
		}
		if k := opts[pick].k; u.cands[k].kind == kindMove {
			plan[i] = k
			u.frozen, u.pinned = true, true
		}
	}
}

// parseCand classifies one token path [src, type, ...].
func (w *world) parseCand(tok []string) (cand, bool) {
	t := w.t
	base := func(s string) (int, bool) {
		i, ok := t.idx[godip.Province(s).Super()]
		return i, ok
	}
	c := cand{tokens: tok, dst: -1, sup: -1, supDst: -1}
	switch {
	case len(tok) == 2 && tok[1] == string(godip.Hold):
		c.kind = kindHold
	case len(tok) == 3 && tok[1] == string(godip.Move):
		d, ok := base(tok[2])
		if !ok {
			return c, false
		}
		if _, ok := t.idx[godip.Province(tok[2])]; !ok {
			return c, false
		}
		c.kind, c.dst = kindMove, d
	case len(tok) == 4 && tok[1] == string(godip.Support):
		a, ok1 := base(tok[2])
		d, ok2 := base(tok[3])
		if !ok1 || !ok2 {
			return c, false
		}
		c.kind, c.sup = kindSupport, a
		if a != d {
			c.supDst = d
		}
	case len(tok) == 4 && tok[1] == string(godip.Convoy):
		// Options combines reachable endpoints, but that does not guarantee that
		// Validate accepts their pair (e.g. an occupied convoyable archipelago).
		// Reject it before planning so the army and fleets can choose another package.
		if nat, err := orders.Convoy(godip.Province(tok[0]), godip.Province(tok[2]), godip.Province(tok[3])).Validate(w.s); err != nil || nat != w.me {
			return c, false
		}
		a, ok1 := base(tok[2])
		d, ok2 := base(tok[3])
		if !ok1 || !ok2 {
			return c, false
		}
		c.kind, c.sup, c.supDst = kindConvoy, a, d
	default:
		return c, false
	}
	return c, true
}

// improve runs hill climbing on plan in place: single-unit changes, a move together with
// one support, and convoy packages (an army move plus the fleet chain that carries it).
func (pl *planner) improve(plan []int) {
	best := pl.eval(plan)
	try := func(changes map[int]int) bool {
		for i := range changes {
			if pl.units[i].frozen {
				return false
			}
		}
		old := map[int]int{}
		for i, k := range changes {
			old[i] = plan[i]
			plan[i] = k
		}
		if v := pl.eval(plan); v > best+1e-9 {
			best = v
			return true
		}
		for i, k := range old {
			plan[i] = k
		}
		return false
	}
	for round := 0; round < pl.w.p.Rounds; round++ {
		improved := false
		for i := range pl.units {
			bestK, bestV := plan[i], best
			if pl.units[i].frozen {
				continue
			}
			cur := plan[i]
			for k := range pl.units[i].cands {
				if k == cur {
					continue
				}
				plan[i] = k
				if v := pl.eval(plan); v > bestV+1e-9 {
					bestK, bestV = k, v
				}
			}
			plan[i] = bestK
			if bestK != cur {
				best = bestV
				improved = true
			}
		}
		for i := range pl.units {
			for k, c := range pl.units[i].cands {
				if c.kind != kindMove || plan[i] == k {
					continue
				}
				if pl.w.isConvoyMove(pl.units[i], c) {
					if ch := pl.convoyPackage(i, c, k); ch != nil && try(ch) {
						improved = true
					}
					continue
				}
				for j := range pl.units {
					if j == i {
						continue
					}
					for kj, cj := range pl.units[j].cands {
						if cj.kind == kindSupport && cj.sup == pl.units[i].base && cj.supDst == c.dst {
							if try(map[int]int{i: k, j: kj}) {
								improved = true
							}
						}
					}
				}
			}
		}
		if !improved {
			break
		}
	}
}

// isConvoyMove reports whether a move needs a convoy (an army moving to a base it cannot
// reach over land).
func (w *world) isConvoyMove(u punit, c cand) bool {
	return u.typ == godip.Army && !w.t.armyCanReach(u.base, c.dst)
}

// convoyPackage builds the changes that move army i with candidate k (move c) and order
// a chain of own fleets to convoy it, or nil if no chain exists.
func (pl *planner) convoyPackage(i int, c cand, k int) map[int]int {
	t := pl.w.t
	army := pl.units[i].base
	// fleet base -> candidate index of its convoy order for this move
	convoyK := map[int]int{}
	for _, u := range pl.units {
		for kj, cj := range u.cands {
			if cj.kind == kindConvoy && cj.sup == army && cj.supDst == c.dst {
				convoyK[u.base] = kj
			}
		}
	}
	path := convoyChain(t, army, c.dst, func(b int) bool { _, ok := convoyK[b]; return ok })
	if path == nil {
		return nil
	}
	ch := map[int]int{i: k}
	for _, fb := range path {
		ch[pl.byB[fb]] = convoyK[fb]
	}
	return ch
}

// convoyChain finds a shortest chain of sea bases (each accepted by ok) from src to dst.
func convoyChain(t *topology, src, dst int, ok func(int) bool) []int {
	prev := map[int]int{}
	seen := map[int]bool{}
	var queue []int
	for _, s := range t.anyAdj[src] {
		if t.pureSea[s] && ok(s) && !seen[s] {
			seen[s] = true
			prev[s] = -1
			queue = append(queue, s)
		}
	}
	for len(queue) > 0 {
		cur := queue[0]
		queue = queue[1:]
		for _, nb := range t.anyAdj[cur] {
			if nb == dst {
				var path []int
				for p := cur; p != -1; p = prev[p] {
					path = append([]int{p}, path...)
				}
				return path
			}
		}
		for _, nb := range t.anyAdj[cur] {
			if t.pureSea[nb] && ok(nb) && !seen[nb] {
				seen[nb] = true
				prev[nb] = cur
				queue = append(queue, nb)
			}
		}
	}
	return nil
}

// dropWasted replaces every wasted order of a free or pinned unit (not an easy blunder) with
// the unit's best order (by eval) that is not wasted in the resulting set, unit by unit in
// unit order, repeating while any is left: a replacement can make another own order wasted
// (a move into the province of a unit that now stays, a support of a move that changed).
// Hold is never wasted itself, so after maxRetarget passes any wasted order left becomes Hold,
// which ends because Hold only ever stays Hold.
func (pl *planner) dropWasted(plan []int) {
	for pass := 0; pass < maxRetarget; pass++ {
		_, wasted := pl.analyze(plan)
		changed := false
		for i := range pl.units {
			if u := pl.units[i]; !wasted[i] || u.frozen && !u.pinned {
				continue
			}
			best, bestV := 0, math.Inf(-1)
			for k := range pl.units[i].cands {
				plan[i] = k
				v, wst := pl.analyze(plan)
				if !wst[i] && v > bestV {
					best, bestV = k, v
				}
			}
			plan[i] = best
			changed = true
			_, wasted = pl.analyze(plan)
		}
		if !changed {
			return
		}
	}
	for changed := true; changed; {
		changed = false
		_, wasted := pl.analyze(plan)
		for i, wst := range wasted {
			if u := pl.units[i]; wst && (!u.frozen || u.pinned) && plan[i] != 0 {
				plan[i] = 0
				changed = true
			}
		}
	}
}

// maxRetarget bounds the passes of dropWasted that re-target wasted orders.
const maxRetarget = 4

// eval is the expected value of a whole order set.
func (pl *planner) eval(plan []int) float64 {
	v, _ := pl.analyze(plan)
	return v
}

// analyze returns the expected value of a whole order set and marks the orders the set
// itself makes fail: a move that cannot succeed (no convoy chain, an own-unit swap, a move into
// a staying own unit, two own moves into one province) and a support or convoy whose own
// supportee does something else. Eval does not penalise them: hill climbing uses such an order
// as a stepping stone (a move into an own unit's province before that unit moves on; a failed
// move counts as staying with no dislodgement risk), and scoring them below Hold made the bots
// hold instead of attacking. dropWasted removes the ones left after hill climbing.
func (pl *planner) analyze(plan []int) (float64, []bool) {
	w := pl.w
	n := len(pl.units)
	wasted := make([]bool, n)
	orders := make([]*cand, n)
	for i := range pl.units {
		orders[i] = &pl.units[i].cands[plan[i]]
	}
	// Strength of moves and holds from supports.
	moveStr := make([]float64, n)
	holdStr := make([]float64, n)
	for i := range orders {
		moveStr[i], holdStr[i] = 1, 1
	}
	convoying := map[int]map[[2]int]bool{} // fleet base -> convoyed (army, dst)
	for j, o := range orders {
		switch o.kind {
		case kindSupport:
			i, ok := pl.byB[o.sup]
			if !ok {
				wasted[j] = true
				continue
			}
			oi := orders[i]
			switch {
			case o.supDst >= 0 && oi.kind == kindMove && oi.dst == o.supDst:
				moveStr[i] += w.supportEff(pl.units[j].base, o.supDst)
			case o.supDst < 0 && oi.kind != kindMove:
				holdStr[i] += w.supportEff(pl.units[j].base, -1)
			default:
				wasted[j] = true
			}
		case kindConvoy:
			if i, ok := pl.byB[o.sup]; !ok || orders[i].kind != kindMove || orders[i].dst != o.supDst {
				wasted[j] = true
			}
			b := pl.units[j].base
			if convoying[b] == nil {
				convoying[b] = map[[2]int]bool{}
			}
			convoying[b][[2]int{o.sup, o.supDst}] = true
		}
	}
	// Raw success of each move.
	raw := make([]float64, n)
	targets := map[int][]int{}
	for i, o := range orders {
		if o.kind != kindMove {
			continue
		}
		u := pl.units[i]
		p := successProb(moveStr[i], w.resist(o.dst))
		if w.isConvoyMove(u, *o) {
			key := [2]int{u.base, o.dst}
			path := convoyChain(w.t, u.base, o.dst, func(b int) bool { return convoying[b][key] })
			if path == nil {
				p = 0
			}
			for _, fb := range path {
				p = float64(p * (1 - w.dislodgeProb(fb, holdStr[pl.byB[fb]])))
			}
		}
		raw[i] = p
		targets[o.dst] = append(targets[o.dst], i)
	}
	// Own-unit conflicts.
	prob := make([]float64, n)
	for i, o := range orders {
		if o.kind != kindMove {
			continue
		}
		p := raw[i]
		if len(targets[o.dst]) > 1 {
			p = 0
		}
		if j, ok := pl.byB[o.dst]; ok {
			oj := orders[j]
			switch {
			case oj.kind != kindMove:
				p = 0
			case oj.dst == pl.units[i].base && !w.isConvoyMove(pl.units[i], *o) && !w.isConvoyMove(pl.units[j], *oj):
				p = 0
			default:
				p = float64(p * raw[j])
			}
		}
		prob[i] = p
	}
	total := 0.0
	ends := map[int]float64{} // base -> probability an own unit ends there
	for i, o := range orders {
		u := pl.units[i]
		if o.kind == kindMove {
			p := prob[i]
			if p == 0 {
				wasted[i] = true
			}
			total += float64(p*o.dstVal) + float64((1-p)*u.stayVal)
			ends[o.dst] += p
			ends[u.base] += 1 - p
		} else {
			pd := w.dislodgeProb(u.base, holdStr[i])
			total += float64((1-pd)*u.stayVal) - float64(pd*unitLoss)
			ends[u.base] += 1 - pd
		}
	}
	dw := w.defendWeight()
	for _, q := range w.t.scs {
		th := w.threat[q]
		if th == 0 {
			continue
		}
		e := ends[q]
		if e > 1 {
			e = 1
		}
		total -= float64(float64((1-e)*th) * dw)
	}
	return total, wasted
}
