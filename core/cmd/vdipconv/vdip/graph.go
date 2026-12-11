package vdip

import (
	"fmt"
	"sort"
)

// Node is one godip graph node: a base province or a coast sub-node.
type Node struct {
	ID string
	// Province is the base province id (equal to ID for base provinces).
	Province string
	// Source is the exact vDiplomacy territory name.
	Source string
	// Land / Sea are the godip node flags.
	Land, Sea bool
	SC        bool
	// Owner is the initial country ("" neutral); only set on base provinces.
	Owner string
}

// Edge is one directed godip edge with its flags (Land = armies pass, Sea = fleets pass).
type Edge struct {
	From, To  string
	Land, Sea bool
}

// Graph is a converted map graph, nodes and edges sorted by id.
type Graph struct {
	Nodes []Node
	Edges []Edge
}

// Graph conversion (the godip convention, checked against godip's own Cold War, Ancient
// Mediterranean and Hundred by the converter tests):
//   - A Sea row is a Sea node, a Land row a Land node, a Coast row a Land+Sea node. A base
//     province with coast rows is a Land node; each coast row is a Sea sub-node "<id>/<xc>".
//   - Every border row gives edges in both directions. Armies pass ⇒ Land flag, fleets pass
//     ⇒ Sea flag; a pair listed twice gets the union of the flags.
//   - Army borders only join base provinces; a coast row with an army border is an error.
//   - Fleet borders join the nodes as named (coast rows as coast sub-nodes). A fleet border
//     between a Sea row and a coast row also gives a one-way Sea edge from the sea to the
//     coast's base province, as godip's own graphs have it (e.g. coldwar soj→nko next to
//     soj↔nko/ec); the base province gets no edge back.

// BuildGraph converts a parsed map with its id table into a godip-style graph.
func BuildGraph(m *Map, ids []IDEntry) (*Graph, error) {
	id := map[string]string{}
	for _, e := range ids {
		id[e.Name] = e.ID
	}
	hasCoasts := map[string]bool{}
	for _, t := range m.Territories {
		if t.Parent != "" {
			hasCoasts[t.Parent] = true
		}
	}
	g := &Graph{}
	for _, t := range m.Territories {
		if t.Deleted {
			continue
		}
		n := Node{ID: id[t.Name], Source: t.Name, SC: t.SC, Owner: t.Owner}
		n.Province = n.ID
		switch {
		case t.Parent != "":
			n.Province = id[t.Parent]
			n.Sea = true
			n.Owner = ""
		case hasCoasts[t.Name]:
			n.Land = true
		case t.Type == "Sea":
			n.Sea = true
		case t.Type == "Land":
			n.Land = true
		default:
			n.Land, n.Sea = true, true
		}
		if n.ID == "" {
			return nil, fmt.Errorf("%s: no id for %q", m.Folder, t.Name)
		}
		g.Nodes = append(g.Nodes, n)
	}
	parent := map[string]string{}
	for _, t := range m.Territories {
		parent[t.Name] = t.Parent
	}
	edges := map[[2]string]*Edge{}
	add := func(a, b string, land, sea bool) {
		for _, k := range [][2]string{{a, b}, {b, a}} {
			e := edges[k]
			if e == nil {
				e = &Edge{From: k[0], To: k[1]}
				edges[k] = e
			}
			e.Land = e.Land || land
			e.Sea = e.Sea || sea
		}
	}
	typ := map[string]string{}
	for _, t := range m.Territories {
		typ[t.Name] = t.Type
	}
	for _, b := range m.Borders {
		if b.Armies {
			if parent[b.A] != "" || parent[b.B] != "" {
				return nil, fmt.Errorf("%s: army border %q-%q touches a coast row", m.Folder, b.A, b.B)
			}
			add(id[b.A], id[b.B], true, false)
		}
		if b.Fleets {
			add(id[b.A], id[b.B], false, true)
			// godip also links a sea to the base province of a coast it touches (one way).
			for _, pair := range [][2]string{{b.A, b.B}, {b.B, b.A}} {
				sea, coast := pair[0], pair[1]
				if typ[sea] == "Sea" && parent[sea] == "" && parent[coast] != "" {
					k := [2]string{id[sea], id[parent[coast]]}
					if edges[k] == nil {
						edges[k] = &Edge{From: k[0], To: k[1]}
					}
					edges[k].Sea = true
				}
			}
		}
	}
	for _, e := range edges {
		g.Edges = append(g.Edges, *e)
	}
	sort.Slice(g.Nodes, func(i, j int) bool { return g.Nodes[i].ID < g.Nodes[j].ID })
	sort.Slice(g.Edges, func(i, j int) bool {
		if g.Edges[i].From != g.Edges[j].From {
			return g.Edges[i].From < g.Edges[j].From
		}
		return g.Edges[i].To < g.Edges[j].To
	})
	return g, nil
}

// BaseCount returns the number of base provinces (coast sub-nodes excluded).
func (g *Graph) BaseCount() int {
	n := 0
	for _, x := range g.Nodes {
		if x.ID == x.Province {
			n++
		}
	}
	return n
}
