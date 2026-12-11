package main

import (
	"bytes"
	"encoding/json"
	"flag"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/common"

	"greatpowers/core"
	"greatpowers/core/cmd/vdipconv/vdip"
	"greatpowers/core/internal/game"
	"greatpowers/core/variants/gen/atlanticcolonies"
	"greatpowers/core/variants/gen/civilwar"
	"greatpowers/core/variants/gen/southamerica4"
	"greatpowers/core/variants/gen/treatyofverdun"
	"greatpowers/core/variants/gen/wwii"
)

// The fixture command `go test ./... -run TestExportFixtures -update` passes -update to every
// test binary; without this declaration this package would fail with "flag provided but not
// defined". The flag has no effect here.
var _ = flag.Bool("update", false, "used only by package core tests")

const (
	cacheDir = "testdata/vdiplomacy"
	genDir   = "../../variants/gen"
)

// genPkg is one generated package seen through its exported tables.
type genPkg struct {
	id      string
	variant common.Variant
	mapping [][2]string // name, id
	skipped []string
	commit  string
	path    string
}

func pkgs() []genPkg {
	var res []genPkg
	add := func(id string, v common.Variant, commit, path string, skipped []string, n int, at func(int) (string, godip.Province)) {
		p := genPkg{id: id, variant: v, skipped: skipped, commit: commit, path: path}
		for i := 0; i < n; i++ {
			name, pid := at(i)
			p.mapping = append(p.mapping, [2]string{name, string(pid)})
		}
		res = append(res, p)
	}
	add("civilwar", civilwar.Variant, civilwar.SourceCommit, civilwar.SourcePath, civilwar.Skipped, len(civilwar.Mapping),
		func(i int) (string, godip.Province) { return civilwar.Mapping[i].Name, civilwar.Mapping[i].ID })
	add("wwii", wwii.Variant, wwii.SourceCommit, wwii.SourcePath, wwii.Skipped, len(wwii.Mapping),
		func(i int) (string, godip.Province) { return wwii.Mapping[i].Name, wwii.Mapping[i].ID })
	add("southamerica4", southamerica4.Variant, southamerica4.SourceCommit, southamerica4.SourcePath, southamerica4.Skipped, len(southamerica4.Mapping),
		func(i int) (string, godip.Province) {
			return southamerica4.Mapping[i].Name, southamerica4.Mapping[i].ID
		})
	add("treatyofverdun", treatyofverdun.Variant, treatyofverdun.SourceCommit, treatyofverdun.SourcePath, treatyofverdun.Skipped, len(treatyofverdun.Mapping),
		func(i int) (string, godip.Province) {
			return treatyofverdun.Mapping[i].Name, treatyofverdun.Mapping[i].ID
		})
	add("atlanticcolonies", atlanticcolonies.Variant, atlanticcolonies.SourceCommit, atlanticcolonies.SourcePath, atlanticcolonies.Skipped, len(atlanticcolonies.Mapping),
		func(i int) (string, godip.Province) {
			return atlanticcolonies.Mapping[i].Name, atlanticcolonies.Mapping[i].ID
		})
	return res
}

func sourceMap(t *testing.T, id string) *vdip.Map {
	t.Helper()
	spec, ok := vdip.SpecByID(id)
	if !ok {
		t.Fatalf("no spec %s", id)
	}
	c, err := vdip.OpenCache(cacheDir)
	if err != nil {
		t.Fatal(err)
	}
	m, err := vdip.ParseMap(spec.Folder, c.Read)
	if err != nil {
		t.Fatal(err)
	}
	return m
}

func TestConvertedIDsAreTheGeneratedPackages(t *testing.T) {
	var want []string
	for _, s := range vdip.Specs {
		if s.Generate {
			want = append(want, s.ID)
		}
	}
	var got []string
	for _, p := range pkgs() {
		got = append(got, p.id)
	}
	sort.Strings(want)
	sort.Strings(got)
	if strings.Join(want, ",") != "atlanticcolonies,civilwar,southamerica4,treatyofverdun,wwii" || strings.Join(got, ",") != strings.Join(want, ",") {
		t.Fatalf("converted %v, packages %v", want, got)
	}
	entries, err := os.ReadDir(genDir)
	if err != nil {
		t.Fatal(err)
	}
	var dirs []string
	for _, e := range entries {
		dirs = append(dirs, e.Name())
	}
	if strings.Join(dirs, ",") != strings.Join(want, ",") {
		t.Fatalf("core/variants/gen holds %v, want %v", dirs, want)
	}
}

// VAL-VAR-001 / VAL-VAR-002: running the converter from the committed cache reproduces the
// committed packages byte for byte (and nothing else is in them).
func TestGeneratedPackagesAreReproducible(t *testing.T) {
	out := t.TempDir()
	if err := run([]string{"-cache", cacheDir, "-out", out}); err != nil {
		t.Fatal(err)
	}
	for _, p := range pkgs() {
		fresh, _ := filepath.Glob(filepath.Join(out, p.id, "*"))
		committed, _ := filepath.Glob(filepath.Join(genDir, p.id, "*"))
		if len(fresh) == 0 || len(fresh) != len(committed) {
			t.Fatalf("%s: %d generated files, %d committed", p.id, len(fresh), len(committed))
		}
		for _, f := range fresh {
			a, _ := os.ReadFile(f)
			b, err := os.ReadFile(filepath.Join(genDir, p.id, filepath.Base(f)))
			if err != nil || !bytes.Equal(a, b) {
				t.Errorf("%s/%s differs from the committed file (rerun `go run ./cmd/vdipconv`): %v", p.id, filepath.Base(f), err)
			}
		}
	}
	// A second run gives identical bytes too (no map-order or time dependence).
	out2 := t.TempDir()
	if err := run([]string{"-cache", cacheDir, "-out", out2}); err != nil {
		t.Fatal(err)
	}
	for _, p := range pkgs() {
		fs, _ := filepath.Glob(filepath.Join(out, p.id, "*"))
		for _, f := range fs {
			a, _ := os.ReadFile(f)
			b, _ := os.ReadFile(filepath.Join(out2, p.id, filepath.Base(f)))
			if !bytes.Equal(a, b) {
				t.Errorf("%s/%s differs between two runs", p.id, filepath.Base(f))
			}
		}
	}
}

func TestRunRejectsUnknownMap(t *testing.T) {
	for _, id := range []string{"nope", "coldwar"} {
		if err := run([]string{"-cache", cacheDir, "-out", t.TempDir(), id}); err == nil {
			t.Errorf("%s: want an error", id)
		}
	}
}

var hashRe = regexp.MustCompile(`\b[0-9a-f]{40}\b`)

// VAL-VAR-003: one 40-character commit hash, the same in the converter and in every generated
// file; the cache manifest records the same commit.
func TestSourceIsPinned(t *testing.T) {
	if !regexp.MustCompile(`^[0-9a-f]{40}$`).MatchString(vdip.SourceCommit) {
		t.Fatalf("SourceCommit %q is not a 40-character hash", vdip.SourceCommit)
	}
	if !strings.Contains(vdip.RawURL("x"), "/"+vdip.SourceCommit+"/") {
		t.Fatalf("RawURL does not use the pinned commit: %s", vdip.RawURL("x"))
	}
	files, _ := filepath.Glob(filepath.Join(genDir, "*", "*.go"))
	if len(files) != 10 {
		t.Fatalf("%d generated files, want 10", len(files))
	}
	for _, f := range files {
		data, _ := os.ReadFile(f)
		hs := hashRe.FindAllString(string(data), -1)
		if len(hs) == 0 {
			t.Errorf("%s: no commit hash", f)
		}
		for _, h := range hs {
			if h != vdip.SourceCommit {
				t.Errorf("%s: hash %s, want %s", f, h, vdip.SourceCommit)
			}
		}
	}
	for _, p := range pkgs() {
		if p.commit != vdip.SourceCommit {
			t.Errorf("%s.SourceCommit = %s", p.id, p.commit)
		}
	}
	man, _ := os.ReadFile(filepath.Join(cacheDir, vdip.ManifestName))
	if !strings.Contains(string(man), "# commit "+vdip.SourceCommit+"\n") {
		t.Errorf("manifest does not record the pinned commit")
	}
}

// VAL-VAR-004: the first comment block of every generated file names the source path, the
// authors/adapters and AGPL-3.0.
func TestGeneratedFilesHaveAttributionHeader(t *testing.T) {
	authors := map[string][]string{
		"civilwar":         {"Emmanuele Ravaioli", "Andrew Newell", "Vincent Maus", "Oliver Auth"},
		"wwii":             {"Synapse"},
		"southamerica4":    {"Joe Janbu", "Oliver Auth"},
		"treatyofverdun":   {"Milan Mach"},
		"atlanticcolonies": {"Safari"},
	}
	for _, p := range pkgs() {
		files, _ := filepath.Glob(filepath.Join(genDir, p.id, "*.go"))
		for _, f := range files {
			data, _ := os.ReadFile(f)
			var block []string
			for _, line := range strings.Split(string(data), "\n") {
				if !strings.HasPrefix(line, "//") {
					break
				}
				block = append(block, line)
			}
			head := strings.Join(block, "\n")
			need := append([]string{p.path, "AGPL-3.0", "Authors:"}, authors[p.id]...)
			for _, s := range need {
				if !strings.Contains(head, s) {
					t.Errorf("%s: first comment block lacks %q", f, s)
				}
			}
		}
	}
}

var idRe = regexp.MustCompile(`^[a-z]{3,4}(/(nc|sc|ec|wc))?$`)

// VAL-VAR-005: each mapping table covers every source territory, ids are unique, lower-case,
// 3–4 letters (coasts <id>/<nc|sc|ec|wc>), and the graph uses exactly the table's ids.
func TestMappingTablesAreComplete(t *testing.T) {
	for _, p := range pkgs() {
		m := sourceMap(t, p.id)
		rows := len(m.Territories)
		if len(p.mapping)+len(p.skipped) != rows {
			t.Errorf("%s: %d table rows + %d skipped, source has %d territories", p.id, len(p.mapping), len(p.skipped), rows)
		}
		for _, s := range p.skipped {
			if !strings.HasSuffix(s, "(deleted)") {
				t.Errorf("%s: skipped %q is not a deleted row", p.id, s)
			}
		}
		names, ids := map[string]bool{}, map[string]bool{}
		for _, e := range p.mapping {
			if names[e[0]] || ids[e[1]] {
				t.Errorf("%s: duplicate row %v", p.id, e)
			}
			names[e[0]], ids[e[1]] = true, true
			if !idRe.MatchString(e[1]) {
				t.Errorf("%s: malformed id %q for %q", p.id, e[1], e[0])
			}
		}
		for _, tr := range m.Territories {
			if !tr.Deleted && !names[tr.Name] {
				t.Errorf("%s: territory %q not in the table", p.id, tr.Name)
			}
		}
		g := p.variant.Graph()
		used := map[string]bool{}
		for _, prov := range g.Provinces() {
			used[string(prov)] = true
			if !ids[string(prov)] {
				t.Errorf("%s: graph id %q not in the table", p.id, prov)
			}
			for to := range g.Edges(prov, false) {
				if !ids[string(to)] {
					t.Errorf("%s: edge target %q not in the table", p.id, to)
				}
			}
		}
		for id := range ids {
			if !used[id] {
				t.Errorf("%s: table id %q has no graph node", p.id, id)
			}
		}
		t.Logf("%s: %d table rows, %d skipped, %d source territories", p.id, len(p.mapping), len(p.skipped), rows)
	}
}

// Expected numbers (validation contract, "Maps 2–10"). wwii nodes: the contract table says
// 186, which counts the two "Messina (… Coast) (deleted)" placeholder rows of install.php;
// those rows have no borders and are not graph nodes, so the graph has 184 nodes.
var expected = map[string]struct{ powers, provinces, nodes, scs, solo int }{
	"civilwar":         {2, 161, 180, 59, 34},
	"wwii":             {5, 166, 184, 74, 45},
	"southamerica4":    {4, 48, 48, 24, 13},
	"treatyofverdun":   {3, 32, 38, 15, 8},
	"atlanticcolonies": {4, 119, 121, 49, 25},
}

// VAL-VAR-007: GraphJSON of the registered variant has the province, node and SC counts and the nations of the source and of the
// Expected numbers table.
func TestGraphCountsMatchSource(t *testing.T) {
	for _, p := range pkgs() {
		// Through the exported API on the registered variant (corecli graph <id> prints the same JSON).
		out, err := core.GraphJSON(p.id)
		if err != nil {
			t.Fatal(err)
		}
		var v game.GraphView
		if err := json.Unmarshal([]byte(out), &v); err != nil {
			t.Fatal(err)
		}
		provinces, scs := 0, 0
		for _, n := range v.Nodes {
			if n.ID == n.Province {
				provinces++
			}
		}
		scs = len(v.SCs)
		m := sourceMap(t, p.id)
		srcNodes, srcBase, srcSC := 0, 0, 0
		for _, tr := range m.Territories {
			if tr.Deleted {
				continue
			}
			srcNodes++
			if tr.Parent == "" {
				srcBase++
			}
			if tr.SC {
				srcSC++
			}
		}
		srcNations := append([]string(nil), m.Countries...)
		sort.Strings(srcNations)
		e := expected[p.id]
		got := fmt.Sprintf("%d/%d/%d/%d/%v", len(v.Nations), provinces, len(v.Nodes), scs, v.Nations)
		src := fmt.Sprintf("%d/%d/%d/%d/%v", len(srcNations), srcBase, srcNodes, srcSC, srcNations)
		if got != src {
			t.Errorf("%s: graph powers/provinces/nodes/SCs/nations %s, source %s", p.id, got, src)
		}
		if len(v.Nations) != e.powers || provinces != e.provinces || len(v.Nodes) != e.nodes || scs != e.scs {
			t.Errorf("%s: graph %s, expected %d/%d/%d/%d", p.id, got, e.powers, e.provinces, e.nodes, e.scs)
		}
		if n := p.variant.SoloSCCount(nil); n != e.solo || n != m.SoloSCs {
			t.Errorf("%s: solo %d, expected %d, source %d", p.id, n, e.solo, m.SoloSCs)
		}
		t.Logf("%s: powers %d provinces %d nodes %d SCs %d solo %d (expected %d/%d/%d/%d/%d)", p.id,
			len(v.Nations), provinces, len(v.Nodes), scs, p.variant.SoloSCCount(nil), e.powers, e.provinces, e.nodes, e.scs, e.solo)
	}
}

// VAL-VAR-008: a new game (NewGame on the registered variant) starts with the units of
// classes/adjudicatorPreGame.php and the SC owners of the install.php "initial country"
// fields. The source is parsed again and mapped through the generated package's table.
func TestStartUnitsMatchSource(t *testing.T) {
	for _, p := range pkgs() {
		if p.id == "civilwar" {
			continue // starts with builds, see TestCivilWarStartsWithBuilds
		}
		m := sourceMap(t, p.id)
		id := map[string]string{}
		for _, e := range p.mapping {
			id[e[0]] = e[1]
		}
		// Through the exported API on the registered variant (corecli new prints the same JSON).
		out, err := core.NewGame(fmt.Sprintf(`{"variant":%q,"seed":1,"human":""}`, p.id))
		if err != nil {
			t.Fatal(err)
		}
		var created struct{ State game.StateView }
		if err := json.Unmarshal([]byte(out), &created); err != nil {
			t.Fatal(err)
		}
		view := created.State
		var got, want []string
		for _, u := range view.Units {
			got = append(got, u.Province+" "+u.Nation+" "+u.Type)
		}
		for _, u := range m.StartUnits {
			want = append(want, id[u.Territory]+" "+u.Country+" "+u.Type)
		}
		sort.Strings(got)
		sort.Strings(want)
		if strings.Join(got, ",") != strings.Join(want, ",") {
			t.Errorf("%s: start units\ngame   %v\nsource %v", p.id, got, want)
		}
		got, want = nil, nil
		for prov, n := range view.SupplyCenters {
			got = append(got, prov+" "+n)
		}
		for _, tr := range m.Territories {
			if tr.SC && tr.Owner != "" {
				want = append(want, id[tr.Name]+" "+tr.Owner)
			}
		}
		sort.Strings(got)
		sort.Strings(want)
		if strings.Join(got, ",") != strings.Join(want, ",") {
			t.Errorf("%s: start SC owners\ngame   %v\nsource %v", p.id, got, want)
		}
		if view.Phase.Year != m.StartYear || view.Phase.Season != "Spring" || view.Phase.Type != "Movement" {
			t.Errorf("%s: start phase %+v, want Spring %d Movement", p.id, view.Phase, m.StartYear)
		}
		t.Logf("%s: %d start units, %d owned SCs, diff empty", p.id, len(view.Units), len(view.SupplyCenters))
	}
}

// Civil War: no units, the 6 owned SCs, and an Adjustment phase where each power may build
// exactly at the 3 SCs vDiplomacy pre-fills (classes/processOrderBuilds.php).
func TestCivilWarStartsWithBuilds(t *testing.T) {
	s, err := civilwar.Variant.Start()
	if err != nil {
		t.Fatal(err)
	}
	if s.Phase().Type() != godip.Adjustment || s.Phase().Season() != godip.Spring || s.Phase().Year() != civilwar.StartYear || len(s.Units()) != 0 {
		t.Fatalf("start %v %v %d, %d units", s.Phase().Season(), s.Phase().Type(), s.Phase().Year(), len(s.Units()))
	}
	// Save/Load rebuilds the phase from (year, season, type): the opening phase must keep its Next.
	if p := civilwar.Variant.Phase(civilwar.StartYear, godip.Spring, godip.Adjustment).Next(); p.Year() != civilwar.StartYear || p.Season() != godip.Spring || p.Type() != godip.Movement {
		t.Fatalf("rebuilt opening phase: next = %v %v %d", p.Season(), p.Type(), p.Year())
	}
	// Later Adjustment phases are classical (Fall), followed by Spring of the next year.
	if p := civilwar.Variant.Phase(civilwar.StartYear, godip.Fall, godip.Adjustment).Next(); p.Year() != civilwar.StartYear+1 || p.Season() != godip.Spring || p.Type() != godip.Movement {
		t.Fatalf("fall adjustment: next = %v %v %d", p.Season(), p.Type(), p.Year())
	}
	want := map[godip.Nation][]string{}
	for _, b := range civilwar.StartBuilds {
		want[b.Nation] = append(want[b.Nation], string(b.Province))
	}
	for _, n := range civilwar.Nations {
		var got []string
		for src := range s.Phase().Options(s, n) {
			got = append(got, string(src.(godip.Province).Super()))
		}
		sort.Strings(got)
		got = uniq(got)
		w := want[n]
		sort.Strings(w)
		if strings.Join(got, ",") != strings.Join(w, ",") || len(w) != 3 {
			t.Errorf("%s: build options at %v, want the 3 pre-filled SCs %v", n, got, w)
		}
	}
	if err := s.Next(); err != nil {
		t.Fatal(err)
	}
	if s.Phase().Type() != godip.Movement || s.Phase().Season() != godip.Spring || s.Phase().Year() != civilwar.StartYear {
		t.Errorf("after the builds: %v %v %d", s.Phase().Season(), s.Phase().Type(), s.Phase().Year())
	}
}

func uniq(s []string) []string {
	var out []string
	for i, x := range s {
		if i == 0 || x != s[i-1] {
			out = append(out, x)
		}
	}
	return out
}

// Every generated variant is a working godip variant: two years of all-hold phases advance
// without errors and every nation has orders to give at the start.
func TestGeneratedVariantsRun(t *testing.T) {
	for _, p := range pkgs() {
		s, err := p.variant.Start()
		if err != nil {
			t.Fatalf("%s: %v", p.id, err)
		}
		for _, n := range p.variant.Nations {
			if len(s.Phase().Options(s, n)) == 0 {
				t.Errorf("%s: %s has no options at the start", p.id, n)
			}
		}
		start := s.Phase().Year()
		for i := 0; i < 12 && s.Phase().Year() < start+2; i++ {
			if err := s.Next(); err != nil {
				t.Fatalf("%s: %v", p.id, err)
			}
		}
		if s.Phase().Year() < start+2 {
			t.Errorf("%s: stuck at %v", p.id, s.Phase())
		}
	}
}
