package game

import (
	"github.com/zond/godip"
	"github.com/zond/godip/state"
)

// landNeighbours returns base-province adjacency between non-sea provinces, over any edge
// of any sub-node.
func landNeighbours(g godip.Graph) map[godip.Province][]godip.Province {
	res := map[godip.Province][]godip.Province{}
	for _, p := range g.Provinces() {
		from := p.Super()
		if ProvinceKind(g, from) == KindSea {
			continue
		}
		for to := range g.Edges(p, false) {
			to = to.Super()
			if to == from || ProvinceKind(g, to) == KindSea {
				continue
			}
			res[from] = append(res[from], to)
		}
	}
	for p := range res {
		res[p] = sortProvinces(dedup(res[p]))
	}
	return res
}

func dedup(ps []godip.Province) []godip.Province {
	seen := map[godip.Province]bool{}
	var out []godip.Province
	for _, p := range ps {
		if !seen[p] {
			seen[p] = true
			out = append(out, p)
		}
	}
	return out
}

// DefaultHomeTerritory assigns every non-SC land or coastal province to the nation whose
// home SC is nearest by land graph distance. Ties and unreachable provinces stay neutral
// (absent from the result).
func DefaultHomeTerritory(g godip.Graph) map[godip.Province]godip.Nation {
	adj := landNeighbours(g)
	dist := map[godip.Nation]map[godip.Province]int{}
	for nat, homes := range HomeSCs(g) {
		d := map[godip.Province]int{}
		queue := append([]godip.Province(nil), homes...)
		for _, h := range homes {
			d[h] = 0
		}
		for len(queue) > 0 {
			cur := queue[0]
			queue = queue[1:]
			for _, nb := range adj[cur] {
				if _, ok := d[nb]; !ok {
					d[nb] = d[cur] + 1
					queue = append(queue, nb)
				}
			}
		}
		dist[nat] = d
	}
	res := map[godip.Province]godip.Nation{}
	for _, p := range BaseProvinces(g) {
		if g.SC(p) != nil || ProvinceKind(g, p) == KindSea {
			continue
		}
		best, owner, tie := -1, godip.Nation(""), false
		for nat, d := range dist {
			v, ok := d[p]
			if !ok {
				continue
			}
			switch {
			case best < 0 || v < best:
				best, owner, tie = v, nat, false
			case v == best:
				tie = true
			}
		}
		if owner != "" && !tie {
			res[p] = owner
		}
	}
	return res
}

// ApplyOccupation recolours non-SC land provinces to the nation of the unit standing there.
// Call it after a Movement or Retreat phase has been resolved.
func ApplyOccupation(g godip.Graph, control map[godip.Province]godip.Nation, s *state.State) {
	for p, u := range s.Units() {
		base := p.Super()
		if g.SC(base) != nil || ProvinceKind(g, base) == KindSea {
			continue
		}
		control[base] = u.Nation
	}
}

// ControlView merges SC ownership with the stored non-SC control.
func ControlView(g godip.Graph, control map[godip.Province]godip.Nation, s *state.State) map[string]string {
	res := map[string]string{}
	for p, n := range control {
		if g.SC(p) == nil && n != "" && n != godip.Neutral {
			res[string(p)] = string(n)
		}
	}
	for p, n := range s.SupplyCenters() {
		if n != "" && n != godip.Neutral {
			res[string(p.Super())] = string(n)
		}
	}
	return res
}
