package vdip

import (
	"fmt"
	"sort"
	"strings"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/ancientmediterranean"
	"github.com/zond/godip/variants/coldwar"
	"github.com/zond/godip/variants/common"
	"github.com/zond/godip/variants/hundred"
)

// godipMap pairs a vDiplomacy map with the godip variant that ships instead of it.
type godipMap struct {
	id      string
	variant common.Variant
	// aliases maps vDiplomacy territory names whose godip long name differs to the godip id
	// (spelling differences only; every alias names the same territory).
	aliases map[string]godip.Province
	// exceptions is the documented edge difference, each "from-to: godip <flags>, vDiplomacy
	// <flags>" (godip ids). Reasons are in core/cmd/vdipconv/README.md "Differences to godip".
	exceptions []string
}

var godipMaps = []godipMap{
	{
		id: "coldwar", variant: coldwar.ColdWarVariant,
		aliases: map[string]godip.Province{"Southwest": "sow", "Tunis": "tun"},
		// North Vietnam–South East Asia: vDiplomacy lets only armies cross (fleets No,
		// armies Yes); godip connects them with godip.Coast..., so fleets cross too.
		exceptions: []string{
			"nvi-sea: godip Land+Sea, vDiplomacy Land",
			"sea-nvi: godip Land+Sea, vDiplomacy Land",
		},
	},
	{
		id: "ancientmediterranean", variant: ancientmediterranean.AncientMediterraneanVariant,
		aliases: map[string]godip.Province{"Massila": "mas", "Sinai": "sii", "Red Sea": "ree"},
	},
	{
		id: "hundred", variant: hundred.HundredVariant,
		aliases: map[string]godip.Province{"Charolais": "cha"},
	},
}

func flagText(land, sea bool) string {
	switch {
	case land && sea:
		return "Land+Sea"
	case land:
		return "Land"
	case sea:
		return "Sea"
	}
	return "none"
}

// godipIDs maps every converted node id to the godip id with the same name.
func godipIDs(t *testing.T, c *Converted, gm godipMap) map[string]string {
	t.Helper()
	// Only real graph nodes: godip's long-name tables also hold stale ids (coldwar "nor").
	byName := map[string]godip.Province{}
	for _, p := range gm.variant.Graph().Provinces() {
		if p.Super() == p {
			byName[strings.ToLower(gm.variant.ProvinceLongNames[p])] = p
		}
	}
	parentOf := map[string]Territory{}
	for _, tr := range c.Map.Territories {
		parentOf[tr.Name] = tr
	}
	res := map[string]string{}
	var missing []string
	for _, e := range c.IDs {
		tr := parentOf[e.Name]
		name := e.Name
		if tr.Parent != "" {
			name = tr.Parent
		}
		gid, ok := gm.aliases[name]
		if !ok {
			gid, ok = byName[strings.ToLower(DisplayName(name))]
		}
		if !ok {
			missing = append(missing, name)
			continue
		}
		if tr.Parent != "" {
			gid = gid.Join(godip.Province(e.ID[strings.Index(e.ID, "/")+1:]))
		}
		res[e.ID] = string(gid)
	}
	if len(missing) > 0 {
		t.Fatalf("%s: no godip id for %q", gm.id, missing)
	}
	return res
}

// edgeDiff compares node sets and directed edge sets (with Land/Sea flags) of a converted map
// and a godip graph. It returns the node differences and the edge differences.
func edgeDiff(t *testing.T, c *Converted, gm godipMap) (nodes, edges []string) {
	gid := godipIDs(t, c, gm)
	g := gm.variant.Graph()
	ours := map[string]Node{}
	for _, n := range c.Graph.Nodes {
		ours[gid[n.ID]] = n
	}
	theirs := map[string]bool{}
	for _, p := range g.Provinces() {
		theirs[string(p)] = true
		n, ok := ours[string(p)]
		if !ok {
			nodes = append(nodes, "only in godip: "+string(p))
			continue
		}
		// Node attributes: flags and SC owner (home SC nation, "Neutral", or none).
		fl := g.Flags(p)
		if w, h := flagText(fl[godip.Land], fl[godip.Sea]), flagText(n.Land, n.Sea); w != h {
			nodes = append(nodes, fmt.Sprintf("%s flags: godip %s, vDiplomacy %s", p, w, h))
		}
		if p.Super() == p {
			w, h := "none", "none"
			if sc := g.SC(p); sc != nil {
				w = string(*sc)
			}
			if n.SC {
				h = string(godip.Neutral)
				if n.Owner != "" {
					h = n.Owner
				}
			}
			if w != h {
				nodes = append(nodes, fmt.Sprintf("%s SC: godip %s, vDiplomacy %s", p, w, h))
			}
		}
	}
	for p := range ours {
		if !theirs[p] {
			nodes = append(nodes, "only in vDiplomacy: "+p)
		}
	}
	want := map[[2]string]string{}
	for _, p := range g.Provinces() {
		for to, fl := range g.Edges(p, false) {
			want[[2]string{string(p), string(to)}] = flagText(fl[godip.Land], fl[godip.Sea])
		}
	}
	got := map[[2]string]string{}
	for _, e := range c.Graph.Edges {
		got[[2]string{gid[e.From], gid[e.To]}] = flagText(e.Land, e.Sea)
	}
	keys := map[[2]string]bool{}
	for k := range want {
		keys[k] = true
	}
	for k := range got {
		keys[k] = true
	}
	for k := range keys {
		w, ok1 := want[k]
		h, ok2 := got[k]
		if !ok1 {
			w = "none"
		}
		if !ok2 {
			h = "none"
		}
		if w != h {
			edges = append(edges, fmt.Sprintf("%s-%s: godip %s, vDiplomacy %s", k[0], k[1], w, h))
		}
	}
	sort.Strings(nodes)
	sort.Strings(edges)
	return nodes, edges
}

// VAL-VAR-009, VAL-VAR-010, VAL-VAR-011: converting vDiplomacy ColdWar, AncMed and Hundred
// gives godip's node set (with node flags and SC owners) and godip's directed edge set with
// Land/Sea flags, modulo the id mapping, except exactly the documented exceptions.
func TestConverterEqualsGodip(t *testing.T) {
	for _, gm := range godipMaps {
		t.Run(gm.id, func(t *testing.T) {
			c := mustLoad(t, gm.id)
			nodes, edges := edgeDiff(t, c, gm)
			t.Logf("%s: %d nodes, %d edges converted; godip %d nodes", gm.id, len(c.Graph.Nodes), len(c.Graph.Edges), len(gm.variant.Graph().Provinces()))
			t.Logf("%s: node differences: %d %v", gm.id, len(nodes), nodes)
			t.Logf("%s: edge differences: %d %v (documented exceptions: %v)", gm.id, len(edges), edges, gm.exceptions)
			if len(nodes) != 0 {
				t.Errorf("node sets differ: %v", nodes)
			}
			want := append([]string(nil), gm.exceptions...)
			sort.Strings(want)
			if strings.Join(edges, "\n") != strings.Join(want, "\n") {
				t.Errorf("edge difference\n%s\nwant exactly the documented exceptions\n%s", strings.Join(edges, "\n"), strings.Join(want, "\n"))
			}
		})
	}
}

// Start units, solo target and nations of the three maps also match godip (informative check
// that the parser reads start data the same way godip's authors did).
func TestConverterStartMatchesGodip(t *testing.T) {
	for _, gm := range godipMaps {
		t.Run(gm.id, func(t *testing.T) {
			c := mustLoad(t, gm.id)
			gid := godipIDs(t, c, gm)
			s, err := gm.variant.Start()
			if err != nil {
				t.Fatal(err)
			}
			var want, got []string
			for p, u := range s.Units() {
				want = append(want, fmt.Sprintf("%s %s %s", p, u.Nation, u.Type))
			}
			for _, u := range c.Map.StartUnits {
				got = append(got, fmt.Sprintf("%s %s %s", gid[c.ID(u.Territory)], u.Country, u.Type))
			}
			sort.Strings(want)
			sort.Strings(got)
			if strings.Join(want, ",") != strings.Join(got, ",") {
				t.Errorf("start units\ngodip      %v\nvDiplomacy %v", want, got)
			}
			if n := gm.variant.SoloSCCount(s); n != c.Map.SoloSCs {
				t.Errorf("solo: godip %d, vDiplomacy %d", n, c.Map.SoloSCs)
			}
			var ns []string
			for _, n := range gm.variant.Nations {
				ns = append(ns, string(n))
			}
			sort.Strings(ns)
			cs := append([]string(nil), c.Map.Countries...)
			sort.Strings(cs)
			if strings.Join(ns, ",") != strings.Join(cs, ",") {
				t.Errorf("nations: godip %v, vDiplomacy %v", ns, cs)
			}
		})
	}
}
