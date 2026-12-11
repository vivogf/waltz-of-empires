package game

import (
	"sort"

	"github.com/zond/godip"

	"greatpowers/core/variants"
)

// Node kinds in GraphJSON. A "coast" node is a coast sub-node such as "stp/nc".
const (
	KindLand    = "land"
	KindCoastal = "coastal"
	KindSea     = "sea"
	KindCoast   = "coast"
)

// GraphNode is one graph node (a base province or a coast).
type GraphNode struct {
	ID       string `json:"id"`
	Province string `json:"province"`
	Kind     string `json:"kind"`
	Name     string `json:"name"`
	SC       bool   `json:"sc"`
}

// GraphEdge is one directed edge with its godip flags (Land, Sea, ...).
type GraphEdge struct {
	From  string   `json:"from"`
	To    string   `json:"to"`
	Flags []string `json:"flags"`
}

// UnitView is a unit as it crosses the contract.
type UnitView struct {
	Province string `json:"province"`
	Nation   string `json:"nation"`
	Type     string `json:"type"`
}

// GraphView is the output of GraphJSON.
type GraphView struct {
	Variant    string              `json:"variant"`
	Nations    []string            `json:"nations"`
	Nodes      []GraphNode         `json:"nodes"`
	Edges      []GraphEdge         `json:"edges"`
	SCs        []string            `json:"scs"`
	HomeSCs    map[string][]string `json:"homeSCs"`
	StartUnits []UnitView          `json:"startUnits"`
}

func sortProvinces(ps []godip.Province) []godip.Province {
	out := append([]godip.Province(nil), ps...)
	sort.Slice(out, func(i, j int) bool { return out[i] < out[j] })
	return out
}

// BaseProvinces returns the sorted base provinces (coast sub-nodes excluded).
func BaseProvinces(g godip.Graph) []godip.Province {
	var res []godip.Province
	for _, p := range g.Provinces() {
		if p.Super() == p {
			res = append(res, p)
		}
	}
	return sortProvinces(res)
}

// ProvinceKind classifies a base province as land, coastal or sea, or a coast sub-node as coast.
func ProvinceKind(g godip.Graph, p godip.Province) string {
	if p.Super() != p {
		return KindCoast
	}
	f := g.AllFlags(p)
	switch {
	case f[godip.Sea] && !f[godip.Land]:
		return KindSea
	case f[godip.Land] && !f[godip.Sea]:
		return KindLand
	default:
		return KindCoastal
	}
}

// HomeSCs returns each nation's home SCs read from the variant graph. Variants that switch
// powers off (classical modes) mark their home SCs Neutral there, so they are excluded.
func HomeSCs(g godip.Graph) map[godip.Nation][]godip.Province {
	res := map[godip.Nation][]godip.Province{}
	for _, p := range g.AllSCs() {
		if n := g.SC(p); n != nil && *n != godip.Neutral && *n != "" {
			res[*n] = append(res[*n], p)
		}
	}
	for n := range res {
		res[n] = sortProvinces(res[n])
	}
	return res
}

// SortedUnits renders a unit map sorted by province.
func SortedUnits(units map[godip.Province]godip.Unit) []UnitView {
	res := make([]UnitView, 0, len(units))
	for p, u := range units {
		res = append(res, UnitView{Province: string(p), Nation: string(u.Nation), Type: string(u.Type)})
	}
	sort.Slice(res, func(i, j int) bool { return res[i].Province < res[j].Province })
	return res
}

// BuildGraph describes a registered variant's graph.
func BuildGraph(e *variants.Entry) (*GraphView, error) {
	g := e.Variant.Graph()
	start, err := StartState(e)
	if err != nil {
		return nil, err
	}
	view := &GraphView{Variant: e.ID, HomeSCs: map[string][]string{}, Nodes: []GraphNode{}, Edges: []GraphEdge{}, SCs: []string{}}
	for _, n := range e.SortedNations() {
		view.Nations = append(view.Nations, string(n))
	}
	for _, p := range sortProvinces(g.Provinces()) {
		view.Nodes = append(view.Nodes, GraphNode{
			ID:       string(p),
			Province: string(p.Super()),
			Kind:     ProvinceKind(g, p),
			Name:     e.Variant.ProvinceLongNames[p],
			SC:       p.Super() == p && g.SC(p) != nil,
		})
		edges := g.Edges(p, false)
		targets := make([]godip.Province, 0, len(edges))
		for to := range edges {
			targets = append(targets, to)
		}
		for _, to := range sortProvinces(targets) {
			flags := []string{}
			for f, on := range edges[to] {
				if on {
					flags = append(flags, string(f))
				}
			}
			sort.Strings(flags)
			view.Edges = append(view.Edges, GraphEdge{From: string(p), To: string(to), Flags: flags})
		}
	}
	for _, p := range sortProvinces(g.AllSCs()) {
		view.SCs = append(view.SCs, string(p))
	}
	for n, ps := range HomeSCs(g) {
		for _, p := range ps {
			view.HomeSCs[string(n)] = append(view.HomeSCs[string(n)], string(p))
		}
	}
	view.StartUnits = SortedUnits(start.Units())
	return view, nil
}
