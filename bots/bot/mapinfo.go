package bot

import (
	"sort"

	"github.com/zond/godip"
)

// unitLoc is a possible unit position: army or fleet at a province or coast.
type unitLoc struct {
	Type godip.UnitType
	Loc  godip.Province
}

// mapInfo is the static map data DumbBot needs, precomputed once per graph.
// Think of it as the indexes of a table: built once, read by every game.
type mapInfo struct {
	provs    []godip.Province // super provinces, sorted
	units    []unitLoc        // every valid unit position, sorted
	unitIdx  map[unitLoc]int
	moves    [][]int // unit idx -> same-type unit idx it can move to
	contrib  [][]int // unit idx -> units whose proximity flows into it (python other_contrib)
	same     [][]int // unit idx -> units in the same province (python self_contrib)
	coasts   map[godip.Province][]godip.Province
	sc       map[godip.Province]bool
	homeSCs  map[godip.Nation][]godip.Province
	canReach map[godip.Province][]int // super province -> unit idx that can move into some coast of it
}

func hasEdge(g godip.Graph, typ godip.UnitType, src, dst godip.Province) bool {
	if typ == godip.Army {
		return g.Flags(dst)[godip.Land] && g.Edges(src, false)[dst][godip.Land]
	}
	return g.Flags(dst)[godip.Sea] && g.Edges(src, false)[dst][godip.Sea]
}

func validUnit(g godip.Graph, u unitLoc) bool {
	if u.Type == godip.Army {
		return u.Loc == u.Loc.Super() && g.Flags(u.Loc)[godip.Land]
	}
	if len(g.Coasts(u.Loc)) > 1 && u.Loc == u.Loc.Super() {
		return false
	}
	return g.Flags(u.Loc)[godip.Sea]
}

// newMapInfo builds the read-only map data; build it once per variant and share it.
func newMapInfo(g godip.Graph) *mapInfo {
	m := &mapInfo{unitIdx: map[unitLoc]int{}, coasts: map[godip.Province][]godip.Province{},
		sc: map[godip.Province]bool{}, homeSCs: map[godip.Nation][]godip.Province{}, canReach: map[godip.Province][]int{}}
	all := g.Provinces()
	sort.Slice(all, func(i, j int) bool { return all[i] < all[j] })
	for _, p := range all {
		if p == p.Super() {
			m.provs = append(m.provs, p)
			cs := g.Coasts(p)
			sort.Slice(cs, func(i, j int) bool { return cs[i] < cs[j] })
			m.coasts[p] = cs
			if g.SC(p) != nil {
				m.sc[p] = true
			}
		}
		for _, t := range []godip.UnitType{godip.Army, godip.Fleet} {
			u := unitLoc{t, p}
			if validUnit(g, u) {
				m.unitIdx[u] = len(m.units)
				m.units = append(m.units, u)
			}
		}
	}
	for _, n := range g.Nations() {
		hs := g.SCs(n)
		sort.Slice(hs, func(i, j int) bool { return hs[i] < hs[j] })
		m.homeSCs[n] = hs
	}
	m.moves = make([][]int, len(m.units))
	m.contrib = make([][]int, len(m.units))
	m.same = make([][]int, len(m.units))
	for i, u := range m.units {
		for j, d := range m.units {
			if d.Type == u.Type && d.Loc.Super() != u.Loc.Super() && hasEdge(g, u.Type, u.Loc, d.Loc) {
				m.moves[i] = append(m.moves[i], j)
			}
			if d.Loc.Super() == u.Loc.Super() {
				m.same[i] = append(m.same[i], j)
			} else if hasEdge(g, d.Type, d.Loc, u.Loc) || hasEdge(g, d.Type, d.Loc, u.Loc.Super()) {
				m.contrib[i] = append(m.contrib[i], j)
			}
		}
	}
	for _, p := range m.provs {
		for j, d := range m.units {
			for _, c := range m.coasts[p] {
				if d.Loc.Super() != p && hasEdge(g, d.Type, d.Loc, c) {
					m.canReach[p] = append(m.canReach[p], j)
					break
				}
			}
		}
	}
	return m
}
