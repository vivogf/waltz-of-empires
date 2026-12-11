package heuristic

import (
	"sort"

	"github.com/zond/godip"
)

type scored struct {
	tokens []string
	unit   int // node of the ordering unit (retreats) or base being built on
	base   int // target base (retreat) or build base
	score  float64
}

// sortScored orders by score, best first; ties by tokens so the result is stable.
func sortScored(xs []scored) {
	sort.SliceStable(xs, func(i, j int) bool {
		if xs[i].score != xs[j].score {
			return xs[i].score > xs[j].score
		}
		return joinTokens(xs[i].tokens) < joinTokens(xs[j].tokens)
	})
}

func joinTokens(t []string) string {
	s := ""
	for _, x := range t {
		s += x + " "
	}
	return s
}

// planRetreats sends every dislodged unit to the best free province; two own units never
// retreat to the same province (both would be destroyed). A unit with no retreat disbands.
func (w *world) planRetreats(paths [][]string) [][]string {
	t := w.t
	dislodged := map[int]godip.UnitType{}
	for prov, u := range w.s.Dislodgeds() {
		if i, ok := t.idx[prov]; ok && u.Nation == w.me {
			dislodged[i] = u.Type
		}
	}
	var moves []scored
	disband := map[int][]string{}
	var units []int
	for _, tok := range paths {
		n, ok := t.idx[godip.Province(tok[0])]
		if !ok {
			continue
		}
		typ, ok := dislodged[n]
		if !ok {
			continue
		}
		if _, seen := disband[n]; !seen {
			units = append(units, n)
			disband[n] = nil
		}
		switch {
		case len(tok) == 2 && tok[1] == string(godip.Disband):
			disband[n] = tok
		case len(tok) == 3 && tok[1] == string(godip.Move):
			d, ok := t.idx[godip.Province(tok[2])]
			if !ok {
				continue
			}
			v := w.value(typ, d)
			if w.threat[t.base[d]] > 0 {
				v += float64(w.threat[t.base[d]] * w.defendWeight())
			}
			moves = append(moves, scored{tokens: tok, unit: n, base: t.base[d], score: w.noisy(v)})
		}
	}
	sortScored(moves)
	done := map[int]bool{}
	taken := map[int]bool{}
	var res [][]string
	for _, m := range moves {
		if done[m.unit] || taken[m.base] {
			continue
		}
		done[m.unit], taken[m.base] = true, true
		res = append(res, m.tokens)
	}
	for _, n := range units {
		if !done[n] && disband[n] != nil {
			res = append(res, disband[n])
		}
	}
	return res
}

// planAdjustment builds on the best free home centres (balance > 0) or disbands the least
// useful units (balance < 0).
func (w *world) planAdjustment(paths [][]string, balance int) [][]string {
	t := w.t
	if balance == 0 {
		return nil
	}
	armies, fleets := 0, 0
	for _, b := range sortedKeysInt(w.units) {
		if u := w.units[b]; u.nation == w.me {
			if u.typ == godip.Army {
				armies++
			} else {
				fleets++
			}
		}
	}
	var cands []scored
	for _, tok := range paths {
		n, ok := t.idx[godip.Province(tok[0])]
		if !ok {
			continue
		}
		b := t.base[n]
		switch {
		case balance > 0 && len(tok) == 3 && tok[1] == string(godip.Build):
			typ := godip.UnitType(tok[2])
			v := w.value(typ, n) + float64(0.3*float64(w.totAdj[b]))
			switch {
			case typ == godip.Fleet && fleets == 0:
				v += 0.15
			case typ == godip.Army && armies == 0:
				v += 0.15
			case typ == godip.Fleet && fleets > armies+1:
				v -= 0.2
			case typ == godip.Army && armies > 2*fleets+2:
				v -= 0.1
			}
			cands = append(cands, scored{tokens: tok, base: b, score: w.noisy(v)})
		case balance < 0 && len(tok) == 2 && tok[1] == string(godip.Disband):
			u, ok := w.units[b]
			if !ok || u.nation != w.me {
				continue
			}
			v := w.value(u.typ, u.node)
			if w.owner[b] == w.me {
				v += float64(0.3 * float64(w.totAdj[b]))
			}
			// Lowest value first: negate so sortScored puts it at the front.
			cands = append(cands, scored{tokens: tok, base: b, score: -w.noisy(v)})
		}
	}
	sortScored(cands)
	need := balance
	if need < 0 {
		need = -need
	}
	used := map[int]bool{}
	var res [][]string
	for _, c := range cands {
		if len(res) == need {
			break
		}
		if used[c.base] {
			continue
		}
		used[c.base] = true
		res = append(res, c.tokens)
	}
	return res
}
