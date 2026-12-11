package core_test

import (
	"encoding/json"
	"reflect"
	"sort"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/ancientmediterranean"
	"github.com/zond/godip/variants/coldwar"
	"github.com/zond/godip/variants/common"
	"github.com/zond/godip/variants/hundred"
	"github.com/zond/godip/variants/northseawars"

	"greatpowers/core"
	"greatpowers/core/variants"
)

// Engine check, not a contract test: the maps whose graph comes from godip ship godip's own
// package (VAL-VAR-012), and GraphJSON equals a dump made here directly from that package.

var godipShipped = map[string]common.Variant{
	"coldwar":              coldwar.ColdWarVariant,
	"ancientmediterranean": ancientmediterranean.AncientMediterraneanVariant,
	"hundred":              hundred.HundredVariant,
	"northseawars":         northseawars.NorthSeaWarsVariant,
}

func funcPtr(f any) uintptr { return reflect.ValueOf(f).Pointer() }

type dumpEdge struct {
	From, To string
	Flags    []string
}

type dumpUnit struct{ Province, Nation, Type string }

type graphDump struct {
	Nodes      map[string]string // id → long name
	SCs        []string
	Homes      map[string][]string
	Edges      []dumpEdge
	StartUnits []dumpUnit
}

func dumpGodip(t *testing.T, v common.Variant) graphDump {
	t.Helper()
	g := v.Graph()
	d := graphDump{Nodes: map[string]string{}, Homes: map[string][]string{}}
	for _, p := range g.Provinces() {
		d.Nodes[string(p)] = v.ProvinceLongNames[p]
		for to, flags := range g.Edges(p, false) {
			e := dumpEdge{From: string(p), To: string(to), Flags: []string{}}
			for f, on := range flags {
				if on {
					e.Flags = append(e.Flags, string(f))
				}
			}
			sort.Strings(e.Flags)
			d.Edges = append(d.Edges, e)
		}
	}
	for _, p := range g.AllSCs() {
		d.SCs = append(d.SCs, string(p))
		if n := g.SC(p); n != nil && *n != godip.Neutral {
			d.Homes[string(*n)] = append(d.Homes[string(*n)], string(p))
		}
	}
	s, err := v.Start()
	if err != nil {
		t.Fatal(err)
	}
	for p, u := range s.Units() {
		d.StartUnits = append(d.StartUnits, dumpUnit{string(p), string(u.Nation), string(u.Type)})
	}
	d.normalise()
	return d
}

func (d *graphDump) normalise() {
	sort.Strings(d.SCs)
	for n := range d.Homes {
		sort.Strings(d.Homes[n])
	}
	sort.Slice(d.Edges, func(i, j int) bool {
		if d.Edges[i].From != d.Edges[j].From {
			return d.Edges[i].From < d.Edges[j].From
		}
		return d.Edges[i].To < d.Edges[j].To
	})
	sort.Slice(d.StartUnits, func(i, j int) bool { return d.StartUnits[i].Province < d.StartUnits[j].Province })
}

func dumpGraphJSON(t *testing.T, id string) graphDump {
	t.Helper()
	out, err := core.GraphJSON(id)
	if err != nil {
		t.Fatal(err)
	}
	var g struct {
		Nodes []struct{ ID, Name string }
		Edges []struct {
			From, To string
			Flags    []string
		}
		SCs        []string `json:"scs"`
		HomeSCs    map[string][]string
		StartUnits []struct{ Province, Nation, Type string }
	}
	if err := json.Unmarshal([]byte(out), &g); err != nil {
		t.Fatal(err)
	}
	d := graphDump{Nodes: map[string]string{}, Homes: g.HomeSCs, SCs: g.SCs}
	for _, n := range g.Nodes {
		d.Nodes[n.ID] = n.Name
	}
	for _, e := range g.Edges {
		d.Edges = append(d.Edges, dumpEdge{e.From, e.To, e.Flags})
	}
	for _, u := range g.StartUnits {
		d.StartUnits = append(d.StartUnits, dumpUnit{u.Province, u.Nation, u.Type})
	}
	d.normalise()
	return d
}

func TestGodipMapsShipGodipDefinitions(t *testing.T) {
	for id, want := range godipShipped {
		e, ok := variants.Get(id)
		if !ok {
			t.Fatalf("%s not registered", id)
		}
		v := e.Variant
		if v.Name != want.Name || funcPtr(v.Graph) != funcPtr(want.Graph) || funcPtr(v.Start) != funcPtr(want.Start) ||
			funcPtr(v.Blank) != funcPtr(want.Blank) || funcPtr(v.Phase) != funcPtr(want.Phase) {
			t.Errorf("%s: registered variant is not godip's %s", id, want.Name)
		}
		got, exp := dumpGraphJSON(t, id), dumpGodip(t, want)
		if !reflect.DeepEqual(got, exp) {
			t.Errorf("%s: GraphJSON differs from the godip graph (%d/%d nodes, %d/%d edges)", id,
				len(got.Nodes), len(exp.Nodes), len(got.Edges), len(exp.Edges))
		}
		t.Logf("%s: GraphJSON = godip %q: %d nodes, %d edges, %d SCs, %d start units", id, want.Name,
			len(got.Nodes), len(got.Edges), len(got.SCs), len(got.StartUnits))
	}
}
