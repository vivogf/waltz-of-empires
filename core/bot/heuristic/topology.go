package heuristic

import (
	"container/heap"
	"sort"

	"github.com/zond/godip"
)

// Costs of one step in the distance tables, in half-steps: an ordinary move costs 2, and a
// sea step of an army (a convoy it may get later) costs 3, so islands still pull armies
// towards the coast across the water, but less than a land route does.
const (
	stepCost   = 2
	seaHopCost = 3
	// maxDist is the largest distance (half-steps) that still adds positional value.
	maxDist = 16
)

// topology is the graph of a variant reduced to integer indices. It depends only on the
// graph, never on the state, and every list in it is sorted, so all loops over it are
// deterministic.
type topology struct {
	nodes []godip.Province // every graph node (base provinces and coasts), sorted
	idx   map[godip.Province]int
	base  []int  // node -> index of its base province node
	land  []bool // node has the Land flag
	sea   []bool // node has the Sea flag
	// pureSea marks base provinces that are sea only (armies can never stand there).
	pureSea []bool
	// armyAdj: base -> bases an army can move to directly.
	armyAdj [][]int
	// fleetAdj: node -> nodes a fleet can move to directly.
	fleetAdj [][]int
	// anyAdj: base -> bases that share any edge with it (used for convoy chains).
	anyAdj [][]int
	// seaAdj: base -> bases reached by a sea edge from any of its nodes.
	seaAdj [][]int
	scs    []int // base nodes that are supply centres, sorted
	// distA[k][b]: half-step distance for an army from base b to SC scs[k] (-1 = none).
	distA [][]int
	// distF[k][n]: half-step distance for a fleet from node n into SC scs[k] (-1 = none).
	distF [][]int
}

func newTopology(g godip.Graph) *topology {
	t := &topology{idx: map[godip.Province]int{}}
	t.nodes = append(t.nodes, g.Provinces()...)
	sort.Slice(t.nodes, func(i, j int) bool { return t.nodes[i] < t.nodes[j] })
	for i, p := range t.nodes {
		t.idx[p] = i
	}
	n := len(t.nodes)
	t.base = make([]int, n)
	t.land = make([]bool, n)
	t.sea = make([]bool, n)
	t.pureSea = make([]bool, n)
	for i, p := range t.nodes {
		b, ok := t.idx[p.Super()]
		if !ok {
			b = i
		}
		t.base[i] = b
		f := g.Flags(p)
		t.land[i], t.sea[i] = f[godip.Land], f[godip.Sea]
	}
	for i := range t.nodes {
		if t.base[i] == i {
			t.pureSea[i] = t.sea[i] && !t.land[i]
		}
	}
	armySet := make([]map[int]bool, n)
	fleetSet := make([]map[int]bool, n)
	anySet := make([]map[int]bool, n)
	seaSet := make([]map[int]bool, n)
	for i := range t.nodes {
		armySet[i], fleetSet[i], anySet[i], seaSet[i] = map[int]bool{}, map[int]bool{}, map[int]bool{}, map[int]bool{}
	}
	for i, p := range t.nodes {
		for q, flags := range g.Edges(p, false) {
			j, ok := t.idx[q]
			if !ok {
				continue
			}
			bi, bj := t.base[i], t.base[j]
			if bi != bj {
				anySet[bi][bj] = true
			}
			if flags[godip.Sea] && bi != bj {
				seaSet[bi][bj] = true
			}
			if flags[godip.Land] && t.base[i] == i && t.land[i] && t.land[j] && bi != bj {
				armySet[bi][bj] = true
			}
			if flags[godip.Sea] && t.sea[i] && t.sea[j] && bi != bj {
				fleetSet[i][j] = true
			}
		}
	}
	t.armyAdj, t.fleetAdj, t.anyAdj, t.seaAdj = sortedLists(armySet), sortedLists(fleetSet), sortedLists(anySet), sortedLists(seaSet)
	for _, p := range g.AllSCs() {
		if i, ok := t.idx[p.Super()]; ok {
			t.scs = append(t.scs, i)
		}
	}
	sort.Ints(t.scs)
	t.scs = dedupInts(t.scs)
	t.computeDistances()
	return t
}

func sortedLists(sets []map[int]bool) [][]int {
	res := make([][]int, len(sets))
	for i, s := range sets {
		for j := range s {
			res[i] = append(res[i], j)
		}
		sort.Ints(res[i])
	}
	return res
}

func dedupInts(xs []int) []int {
	var res []int
	for i, x := range xs {
		if i == 0 || x != xs[i-1] {
			res = append(res, x)
		}
	}
	return res
}

type wedge struct{ to, cost int }

// computeDistances fills distA and distF with reverse shortest paths from every SC.
func (t *topology) computeDistances() {
	n := len(t.nodes)
	// Army value graph over base nodes: land moves, plus sea hops through pure sea provinces.
	armyRev := make([][]wedge, n)
	for b := range t.nodes {
		if t.base[b] != b {
			continue
		}
		if t.land[b] {
			for _, c := range t.armyAdj[b] {
				armyRev[c] = append(armyRev[c], wedge{b, stepCost})
			}
		}
		if t.land[b] || t.pureSea[b] {
			for _, s := range t.seaAdj[b] {
				if t.pureSea[s] || (t.pureSea[b] && t.land[s]) {
					armyRev[s] = append(armyRev[s], wedge{b, seaHopCost})
				}
			}
		}
	}
	fleetRev := make([][]wedge, n)
	for i := range t.nodes {
		for _, j := range t.fleetAdj[i] {
			fleetRev[j] = append(fleetRev[j], wedge{i, stepCost})
		}
	}
	for _, q := range t.scs {
		var srcA, srcF []int
		if t.land[q] {
			srcA = []int{q}
		}
		for i := range t.nodes {
			if t.base[i] == q && t.sea[i] {
				srcF = append(srcF, i)
			}
		}
		t.distA = append(t.distA, dijkstra(armyRev, srcA))
		t.distF = append(t.distF, dijkstra(fleetRev, srcF))
	}
}

type pqItem struct{ node, dist int }
type pq []pqItem

func (p pq) Len() int { return len(p) }
func (p pq) Less(i, j int) bool {
	if p[i].dist != p[j].dist {
		return p[i].dist < p[j].dist
	}
	return p[i].node < p[j].node
}
func (p pq) Swap(i, j int) { p[i], p[j] = p[j], p[i] }
func (p *pq) Push(x any)   { *p = append(*p, x.(pqItem)) }
func (p *pq) Pop() any {
	old := *p
	x := old[len(old)-1]
	*p = old[:len(old)-1]
	return x
}

func dijkstra(adj [][]wedge, sources []int) []int {
	dist := make([]int, len(adj))
	for i := range dist {
		dist[i] = -1
	}
	h := &pq{}
	for _, s := range sources {
		dist[s] = 0
		heap.Push(h, pqItem{s, 0})
	}
	for h.Len() > 0 {
		it := heap.Pop(h).(pqItem)
		if it.dist > dist[it.node] {
			continue
		}
		for _, e := range adj[it.node] {
			d := it.dist + e.cost
			if dist[e.to] < 0 || d < dist[e.to] {
				dist[e.to] = d
				heap.Push(h, pqItem{e.to, d})
			}
		}
	}
	return dist
}

// armyCanReach reports whether an army at base b can move to base c without a convoy.
func (t *topology) armyCanReach(b, c int) bool {
	l := t.armyAdj[b]
	k := sort.SearchInts(l, c)
	return k < len(l) && l[k] == c
}

// reach lists the bases a unit of type typ at node n can move to without a convoy.
func (t *topology) reach(typ godip.UnitType, n int) []int {
	if typ == godip.Army {
		return t.armyAdj[t.base[n]]
	}
	var res []int
	for _, m := range t.fleetAdj[n] {
		res = append(res, t.base[m])
	}
	sort.Ints(res)
	return dedupInts(res)
}
