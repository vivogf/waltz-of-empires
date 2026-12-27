package veyrnel

import (
	"slices"
	"testing"

	"github.com/zond/godip"
)

func TestBoardCountsAndTerrain(t *testing.T) {
	g := Graph()
	if got := len(g.Provinces()); got != 68 {
		t.Fatalf("provinces = %d, want 68", got)
	}
	ids := map[godip.Province]bool{}
	names := map[string]bool{}
	land, sea, centres := 0, 0, 0
	for _, p := range board {
		if p.id == "" || p.id.Super() != p.id || ids[p.id] || p.name == "" || names[p.name] {
			t.Fatalf("invalid or duplicate province id/name: %q %q", p.id, p.name)
		}
		ids[p.id], names[p.name] = true, true
		if Variant.ProvinceLongNames[p.id] != p.name {
			t.Errorf("%s: missing province name %q", p.id, p.name)
		}
		flags := g.Flags(p.id)
		if flags[godip.Land] != (p.kind != "sea") || flags[godip.Sea] != (p.kind != "land") {
			t.Errorf("%s: %s terrain flags = %v", p.id, p.kind, flags)
		}
		if flags[godip.Land] {
			land++
		} else {
			sea++
		}
		owner := g.SC(p.id)
		if p.centre == "" {
			if owner != nil {
				t.Errorf("%s: ordinary province marked as a centre", p.id)
			}
		} else {
			centres++
			if !flags[godip.Land] || owner == nil || *owner != p.centre {
				t.Errorf("%s: expected a land supply centre for %s, got %v", p.id, p.centre, owner)
			}
		}
	}
	if land != 57 || sea != 11 || centres != 30 || len(g.AllSCs()) != 30 {
		t.Fatalf("land/sea/centres = %d/%d/%d, graph has %d centres; want 57/11/30", land, sea, centres, len(g.AllSCs()))
	}
}

func TestBordersAreReciprocalAndConnected(t *testing.T) {
	g := Graph()
	seen := map[[2]godip.Province]bool{}
	for _, b := range links {
		pair := [2]godip.Province{min(b.a, b.b), max(b.a, b.b)}
		if pair[0] == pair[1] || seen[pair] || (!b.land && !b.sea) {
			t.Fatalf("invalid or duplicate border: %+v", b)
		}
		seen[pair] = true
		for _, edge := range [][2]godip.Province{{b.a, b.b}, {b.b, b.a}} {
			from, to := edge[0], edge[1]
			flags := g.Edges(from, false)[to]
			if len(flags) == 0 || flags[godip.Land] != b.land || flags[godip.Sea] != b.sea {
				t.Errorf("%s -> %s: flags = %v, want land=%v sea=%v", from, to, flags, b.land, b.sea)
			}
			for flag := range flags {
				if !g.Flags(from)[flag] || !g.Flags(to)[flag] {
					t.Errorf("%s -> %s: %s edge joins incompatible terrains", from, to, flag)
				}
			}
		}
	}

	provinces := g.Provinces()
	reachable := reachableProvinces(g, provinces[0], "")
	edges := 0
	for _, p := range provinces {
		edges += len(g.Edges(p, false))
		if !reachable[p] {
			t.Errorf("unreachable province %s", p)
		}
	}
	if len(links) != 176 || edges != 352 {
		t.Errorf("graph has %d directed edges for %d listed borders, want 352/176", edges, len(links))
	}
}

func reachableProvinces(g godip.Graph, start godip.Province, terrain godip.Flag) map[godip.Province]bool {
	queue := []godip.Province{start}
	reachable := map[godip.Province]bool{start: true}
	for len(queue) != 0 {
		p := queue[0]
		queue = queue[1:]
		for q, flags := range g.Edges(p, false) {
			if (terrain == "" || flags[terrain]) && !reachable[q] {
				reachable[q] = true
				queue = append(queue, q)
			}
		}
	}
	return reachable
}

func TestFleetsCanReachEveryCoast(t *testing.T) {
	s, err := Start()
	if err != nil {
		t.Fatal(err)
	}
	g := s.Graph()
	fleets := 0
	for p, u := range s.Units() {
		if u.Type != godip.Fleet {
			continue
		}
		fleets++
		sea := reachableProvinces(g, p, godip.Sea)
		for _, q := range g.Provinces() {
			if g.Flags(q)[godip.Sea] && !sea[q] {
				t.Errorf("starting fleet at %s cannot reach %s", p, q)
			}
		}
	}
	if fleets == 0 {
		t.Fatal("no starting fleets")
	}
}

func TestStartHomesAndUnits(t *testing.T) {
	want := []godip.Nation{"Seymora", "Avelmar", "Nelvaris", "Tulmara", "Orsent", "Tavrenia"}
	if !slices.Equal(Variant.Nations, want) {
		t.Fatalf("nations = %v, want %v", Variant.Nations, want)
	}
	s, err := Start()
	if err != nil {
		t.Fatal(err)
	}
	if p := s.Phase(); p.Year() != 3018 || p.Season() != godip.Spring || p.Type() != godip.Movement {
		t.Fatalf("start phase = %v, want Spring 3018 Movement", p)
	}
	if len(s.SupplyCenters()) != 18 || len(s.Units()) != 18 || len(s.Graph().SCs(godip.Neutral)) != 12 {
		t.Fatalf("want 18 owned centres and units and 12 neutral centres, got %d/%d/%d",
			len(s.SupplyCenters()), len(s.Units()), len(s.Graph().SCs(godip.Neutral)))
	}
	for _, n := range want {
		neutralMoves := map[godip.Province]bool{}
		homes := s.Graph().SCs(n)
		if len(homes) != 3 {
			t.Fatalf("%s: %d home centres, want 3", n, len(homes))
		}
		for _, p := range homes {
			u := s.Units()[p]
			if s.SupplyCenters()[p] != n || u.Nation != n {
				t.Errorf("%s: missing home centre or starting unit of %s", p, n)
			}
			flags := s.Graph().Flags(p)
			if !(u.Type == godip.Army && flags[godip.Land]) && !(u.Type == godip.Fleet && flags[godip.Sea]) {
				t.Errorf("%s: starting %s cannot stand on %v", p, u.Type, flags)
			}
			for q, edge := range s.Graph().Edges(p, false) {
				owner := s.Graph().SC(q)
				if owner == nil || *owner == n {
					continue
				}
				if *owner != godip.Neutral {
					t.Errorf("starting homes %s and %s are adjacent across powers %s and %s", p, q, n, *owner)
				} else if (u.Type == godip.Army && edge[godip.Land]) || (u.Type == godip.Fleet && edge[godip.Sea]) {
					neutralMoves[q] = true
				}
			}
		}
		if count := len(neutralMoves); count < 2 || count > 3 {
			t.Errorf("%s can directly reach %d neutral centres, want 2–3", n, count)
		}
	}
	for _, p := range s.Graph().SCs(godip.Neutral) {
		if _, owned := s.SupplyCenters()[p]; owned {
			t.Errorf("neutral centre %s is owned at the start", p)
		}
	}
}
