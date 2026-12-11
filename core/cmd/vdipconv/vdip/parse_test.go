package vdip

import (
	"fmt"
	"reflect"
	"strings"
	"testing"
)

// memFiles serves a small in-memory vDiplomacy tree.
func memFiles(files map[string]string) Files {
	return func(path string) ([]byte, error) {
		s, ok := files[path]
		if !ok {
			return nil, fmt.Errorf("no file %s", path)
		}
		return []byte(s), nil
	}
}

const tinyVariant = `<?php
class TinyVariant extends WDVariant {
	public $fullName   = 'Tiny';
	public $author     = 'A. Author';
	public $adapter    = 'B. Adapter';
	public $countries=array('Red','Blue');
	public function __construct() {
		parent::__construct();
		$this->variantClasses['drawMap']            = 'Tiny';
		$this->variantClasses['adjudicatorPreGame'] = 'Tiny';
	}
	public function turnAsDate($turn) {
		if ( $turn==-1 ) return "Pre-game";
		else return ( $turn % 2 ? "Autumn, " : "Spring, " ).(floor($turn/2) + 1900);
	}
}
?>`

// Territory X has a North and a South coast; Sea N touches the north coast, Sea S the south
// coast; Land L borders X by army only; Y is a plain coastal province.
const tinyInstall = `<?php
$territoryRawData=array(
	array('X', 'Coast', 'Yes', 1, 0, 0, 0, 0),
	array('X (North Coast)', 'Coast', 'No', 0, 0, 0, 0, 0),
	array('X (South Coast)', 'Coast', 'No', 0, 0, 0, 0, 0),
	array('North Sea', 'Sea', 'No', 0, 0, 0, 0, 0),
	array('South Sea', 'Sea', 'No', 0, 0, 0, 0, 0),
	array('L', 'Land', 'No', 2, 0, 0, 0, 0), // a comment
	array('Gor&eacute;e', 'Coast', 'Yes', 0, 0, 0, 0, 0),
	array('Drake\\\'s Y', 'Coast', 'Yes', 2, 0, 0, 0, 0),
	array('X (East Coast) (deleted)', 'Sea', 'No', 0, 0, 0, 0, 0)
);
foreach($territoryRawData as $territoryRawRow)
{
	list($name, $type, $supply, $countryID, $x, $y, $sx, $sy)=$territoryRawRow;
	new InstallTerritory($name, $type, $supply, $countryID, $x, $y, $sx, $sy);
}
$bordersRawData=array(
	array('X (North Coast)','North Sea','Yes','No'),
	array('X (South Coast)','South Sea','Yes','No'),
	array('X','L','No','Yes'),
	array('X','Gor&eacute;e','No','Yes'),
	array('X (South Coast)','Gor&eacute;e','Yes','No'),
	array('North Sea','South Sea','Yes','No'),
	array('Gor&eacute;e','South Sea','Yes','No'),
	array('Gor&eacute;e','Drake\\\'s Y','Yes','Yes'),
	array('L','Drake\\\'s Y','No','Yes'),
	/* the same pair twice: flags are joined */
	array('Drake\\\'s Y','L','No','Yes')
);
?>`

const tinyPreGame = `<?php
class TinyVariant_adjudicatorPreGame extends adjudicatorPreGame {
	protected $countryUnits = array(
		'Red'  => array('X (North Coast)' => 'Fleet'),
		'Blue' => array('Drake\\\'s Y' => 'Army', 'L' => 'Army'),
	);
}`

func tinyFiles() map[string]string {
	return map[string]string{
		"variants/Tiny/variant.php":                    tinyVariant,
		"variants/Tiny/install.php":                    tinyInstall,
		"variants/Tiny/classes/adjudicatorPreGame.php": tinyPreGame,
	}
}

var tinySpec = Spec{ID: "tiny", Folder: "Tiny", Generate: true, Attribution: "Tiny — test map.", Classes: classes()}

func loadTiny(t *testing.T) *Converted {
	t.Helper()
	c, err := Load(tinySpec, memFiles(tinyFiles()))
	if err != nil {
		t.Fatal(err)
	}
	return c
}

func edgesOf(g *Graph) map[string]string {
	res := map[string]string{}
	for _, e := range g.Edges {
		res[e.From+"-"+e.To] = flagText(e.Land, e.Sea)
	}
	return res
}

// VAL-VAR-006: "X (North Coast)" and "X (South Coast)" become x/nc and x/sc under x; fleet
// borders of the coast names attach to the sub-nodes, army borders to the parent, and the
// sub-nodes have no army edges.
func TestCoastsBecomeSubNodesWithFleetOnlyEdges(t *testing.T) {
	c := loadTiny(t)
	x := c.ID("X")
	if x != "xaa" {
		t.Fatalf("id of X = %q", x)
	}
	nc, sc := c.ID("X (North Coast)"), c.ID("X (South Coast)")
	if nc != x+"/nc" || sc != x+"/sc" {
		t.Fatalf("coast ids = %q %q, want %s/nc %s/sc", nc, sc, x, x)
	}
	nodes := map[string]Node{}
	for _, n := range c.Graph.Nodes {
		nodes[n.ID] = n
	}
	// Fact 1: sub-nodes under parent x, Sea-only nodes; the parent is a Land node.
	for _, id := range []string{nc, sc} {
		n := nodes[id]
		if n.Province != x || !n.Sea || n.Land {
			t.Errorf("node %s = %+v, want a Sea sub-node of %s", id, n, x)
		}
	}
	if p := nodes[x]; !p.Land || p.Sea || !p.SC || p.Owner != "Red" {
		t.Errorf("parent %s = %+v, want a Land SC of Red", x, p)
	}
	e := edgesOf(c.Graph)
	ns, ss, l, gor := c.ID("North Sea"), c.ID("South Sea"), c.ID("L"), c.ID("Gor&eacute;e")
	// Fact 2: fleet borders of the coast names attach to the sub-nodes (both directions).
	for _, k := range []string{nc + "-" + ns, ns + "-" + nc, sc + "-" + ss, ss + "-" + sc, sc + "-" + gor, gor + "-" + sc} {
		if e[k] != "Sea" {
			t.Errorf("edge %s = %q, want Sea", k, e[k])
		}
	}
	// Army borders attach to the parent.
	for _, k := range []string{x + "-" + l, l + "-" + x, x + "-" + gor, gor + "-" + x} {
		if e[k] != "Land" {
			t.Errorf("edge %s = %q, want Land", k, e[k])
		}
	}
	// godip convention: a sea touching a coast also has a one-way Sea edge to the parent.
	for _, k := range []string{ns + "-" + x, ss + "-" + x} {
		if e[k] != "Sea" {
			t.Errorf("edge %s = %q, want Sea", k, e[k])
		}
	}
	// Fact 3: the sub-nodes have no army edges (in or out), and the parent has no sea edge out.
	for _, ed := range c.Graph.Edges {
		if (ed.From == nc || ed.From == sc || ed.To == nc || ed.To == sc) && ed.Land {
			t.Errorf("army edge at a coast: %+v", ed)
		}
		if ed.From == x && ed.Sea {
			t.Errorf("sea edge out of the parent: %+v", ed)
		}
	}
	// A pair listed twice keeps one edge per direction.
	if y := c.ID(`Drake\'s Y`); e[l+"-"+y] != "Land" || e[y+"-"+l] != "Land" {
		t.Errorf("duplicate border: %v / %v", e[l+"-"+y], e[y+"-"+l])
	}
}

func TestCoastArmyBorderIsAnError(t *testing.T) {
	f := tinyFiles()
	f["variants/Tiny/install.php"] = strings.Replace(tinyInstall, `array('X (North Coast)','North Sea','Yes','No'),`, `array('X (North Coast)','North Sea','Yes','Yes'),`, 1)
	if _, err := Load(tinySpec, memFiles(f)); err == nil || !strings.Contains(err.Error(), "army border") {
		t.Fatalf("err = %v, want an army-border error", err)
	}
}

func TestParseTinyMap(t *testing.T) {
	c := loadTiny(t)
	m := c.Map
	if m.FullName != "Tiny" || m.Author != "A. Author" || m.Adapter != "B. Adapter" || m.StartYear != 1900 {
		t.Errorf("variant facts = %q %q %q %d", m.FullName, m.Author, m.Adapter, m.StartYear)
	}
	if !reflect.DeepEqual(m.Countries, []string{"Red", "Blue"}) || m.Layout != "countryID" {
		t.Errorf("countries %v layout %s", m.Countries, m.Layout)
	}
	// 3 SCs, no supplyCenterTarget: vDiplomacy default floor(3/2)+1.
	if m.SoloSCs != 2 {
		t.Errorf("solo = %d, want 2", m.SoloSCs)
	}
	if len(c.Skipped) != 1 || c.Skipped[0] != "X (East Coast) (deleted)" {
		t.Errorf("skipped = %v", c.Skipped)
	}
	if len(c.IDs) != 8 || len(c.Graph.Nodes) != 8 || c.Graph.BaseCount() != 6 {
		t.Errorf("ids %d nodes %d base %d, want 8 8 6", len(c.IDs), len(c.Graph.Nodes), c.Graph.BaseCount())
	}
	want := []Unit{{"Red", "X (North Coast)", "Fleet"}, {"Blue", `Drake\'s Y`, "Army"}, {"Blue", "L", "Army"}}
	if !reflect.DeepEqual(m.StartUnits, want) {
		t.Errorf("start units = %v", m.StartUnits)
	}
	if got := DisplayName(`Drake\'s Y`); got != "Drake's Y" {
		t.Errorf("DisplayName = %q", got)
	}
	if got := DisplayName("Gor&eacute;e"); got != "Gorée" {
		t.Errorf("DisplayName = %q", got)
	}
	if got := c.ID("Gor&eacute;e"); got != "gor" {
		t.Errorf("id of Gorée = %q, want gor", got)
	}
}

// The second row layout (South America 4, Hundred): owner name last, "Neutral" for none.
func TestParseOwnerNameLayout(t *testing.T) {
	f := tinyFiles()
	f["variants/Tiny/install.php"] = `<?php
$territoryRawData=array(
	array('A', 'Coast', 'Yes', 0, 0, 0, 0, 'Blue'),
	array('B', 'Land', 'No', 0, 0, 0, 0, 'Neutral'),
	array('C', 'Sea', 'No', 0, 0, 0, 0, 'Neutral'),
);
foreach($territoryRawData as $territoryRawRow)
{
	list($name, $type, $supply, $x, $y, $sx, $sy, $country)=$territoryRawRow;
}
$bordersRawData=array(
	array('A','B','No','Yes'),
	array('A','C','Yes','No'),
);`
	f["variants/Tiny/classes/adjudicatorPreGame.php"] = `<?php protected $countryUnits = array('Blue' => array('A' => 'Fleet'));`
	c, err := Load(tinySpec, memFiles(f))
	if err != nil {
		t.Fatal(err)
	}
	if c.Map.Layout != "country" {
		t.Errorf("layout = %s", c.Map.Layout)
	}
	owners := map[string]string{}
	for _, tr := range c.Map.Territories {
		owners[tr.Name] = tr.Owner
	}
	if !reflect.DeepEqual(owners, map[string]string{"A": "Blue", "B": "", "C": ""}) {
		t.Errorf("owners = %v", owners)
	}
}

func TestParseRejectsBadInput(t *testing.T) {
	cases := map[string]func(map[string]string){
		"unknown territory in border": func(f map[string]string) {
			f["variants/Tiny/install.php"] = strings.Replace(tinyInstall, `array('X','L','No','Yes'),`, `array('X','Nowhere','No','Yes'),`, 1)
		},
		"border of a deleted row": func(f map[string]string) {
			f["variants/Tiny/install.php"] = strings.Replace(tinyInstall, `array('X','L','No','Yes'),`, `array('X','X (East Coast) (deleted)','No','Yes'),`, 1)
		},
		"unknown rule class": func(f map[string]string) {
			f["variants/Tiny/variant.php"] = strings.Replace(tinyVariant, `$this->variantClasses['drawMap']`, `$this->variantClasses['adjudicatorDiplomacy'] = 'Tiny'; $this->variantClasses['drawMap']`, 1)
		},
		"unknown country id": func(f map[string]string) {
			f["variants/Tiny/install.php"] = strings.Replace(tinyInstall, `array('L', 'Land', 'No', 2,`, `array('L', 'Land', 'No', 3,`, 1)
		},
		"unknown start territory": func(f map[string]string) {
			f["variants/Tiny/classes/adjudicatorPreGame.php"] = strings.Replace(tinyPreGame, `'L' => 'Army'`, `'Q' => 'Army'`, 1)
		},
	}
	for name, mutate := range cases {
		t.Run(name, func(t *testing.T) {
			f := tinyFiles()
			mutate(f)
			if _, err := Load(tinySpec, memFiles(f)); err == nil {
				t.Fatal("want an error")
			}
		})
	}
}

func TestIDCandidates(t *testing.T) {
	cases := map[string]string{
		"Moscow":               "mos",
		"North Carolina":       "nca",
		"New York City":        "nyc",
		"Gulf of Mexico":       "gme",
		"Gor&eacute;e":         "gor",
		"Maranh&atilde;o":      "mar",
		`East Rupert\'s Land`:  "erl",
		"S&atilde;o Salvador":  "ssa",
		"Bay of the Mountains": "bmo",
	}
	for name, want := range cases {
		if got := idCandidates(name)[0]; got != want {
			t.Errorf("%q: first candidate %q, want %q", name, got, want)
		}
	}
}

// Rows that cannot describe a godip graph are errors, never guessed into edges or units.
func TestParseRejectsMalformedRows(t *testing.T) {
	install := func(old, new string) func(map[string]string) {
		return func(f map[string]string) {
			if !strings.Contains(tinyInstall, old) {
				panic("fixture text not found: " + old)
			}
			f["variants/Tiny/install.php"] = strings.Replace(tinyInstall, old, new, 1)
		}
	}
	preGame := func(old, new string) func(map[string]string) {
		return func(f map[string]string) {
			if !strings.Contains(tinyPreGame, old) {
				panic("fixture text not found: " + old)
			}
			f["variants/Tiny/classes/adjudicatorPreGame.php"] = strings.Replace(tinyPreGame, old, new, 1)
		}
	}
	cases := []struct {
		name   string
		mutate func(map[string]string)
		want   string
	}{
		{"army border on a Sea row", install(`array('North Sea','South Sea','Yes','No'),`, `array('North Sea','South Sea','Yes','Yes'),`),
			`army border "North Sea"-"South Sea" touches the Sea "North Sea"`},
		{"army border on a coast row", install(`array('X (North Coast)','North Sea','Yes','No'),`, `array('X (North Coast)','L','No','Yes'),`),
			`army border "X (North Coast)"-"L" touches the coast row "X (North Coast)"`},
		{"fleet border on a Land row", install(`array('X','L','No','Yes'),`, "array('X','L','No','Yes'),\n\tarray('L','South Sea','Yes','No'),"),
			`fleet border "L"-"South Sea" touches the Land territory "L"`},
		{"fleet border on a split-coast parent", install(`array('X','Gor&eacute;e','No','Yes'),`, `array('X','Gor&eacute;e','Yes','Yes'),`),
			`fleet border "X"-"Gor&eacute;e" touches "X", which has coast rows`},
		{"border with neither flag", install(`array('North Sea','South Sea','Yes','No'),`, `array('North Sea','South Sea','No','No'),`),
			`border "North Sea"-"South Sea": neither fleets nor armies pass`},
		{"coast row of a Sea parent", install(`array('L', 'Land', 'No', 2, 0, 0, 0, 0), // a comment`, "array('North Sea (East Coast)', 'Coast', 'No', 0, 0, 0, 0, 0),\n\tarray('L', 'Land', 'No', 2, 0, 0, 0, 0),"),
			`coast "North Sea (East Coast)" of the Sea territory "North Sea"`},
		{"army start unit on a Sea", preGame(`'L' => 'Army'`, `'North Sea' => 'Army'`),
			`$countryUnits[Blue]: army on the Sea row "North Sea"`},
		{"army start unit on a coast row", preGame(`'X (North Coast)' => 'Fleet'`, `'X (North Coast)' => 'Army'`),
			`$countryUnits[Red]: army on the coast row "X (North Coast)"`},
		{"fleet start unit on a split-coast parent", preGame(`'X (North Coast)' => 'Fleet'`, `'X' => 'Fleet'`),
			`$countryUnits[Red]: fleet on "X", which has coast rows`},
		{"fleet start unit on a Land row", preGame(`'L' => 'Army'`, `'L' => 'Fleet'`),
			`$countryUnits[Blue]: fleet on the Land row "L"`},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			f := tinyFiles()
			c.mutate(f)
			_, err := Load(tinySpec, memFiles(f))
			if err == nil || !strings.Contains(err.Error(), c.want) {
				t.Fatalf("err = %v, want it to contain %s", err, c.want)
			}
		})
	}
}

// The same unit checks apply to the first-turn builds (Civil War processOrderBuilds).
func TestParseRejectsMalformedPreBuilds(t *testing.T) {
	f := tinyFiles()
	f["variants/Tiny/variant.php"] = strings.Replace(tinyVariant, `$this->variantClasses['drawMap']`, `$this->variantClasses['processOrderBuilds'] = 'Tiny'; $this->variantClasses['drawMap']`, 1)
	spec := tinySpec
	spec.Classes = classes("processOrderBuilds")
	f["variants/Tiny/classes/processOrderBuilds.php"] = `<?php protected $countryUnits = array('Blue' => array('North Sea' => 'Army'));`
	if _, err := Load(spec, memFiles(f)); err == nil || !strings.Contains(err.Error(), `army on the Sea row "North Sea"`) {
		t.Fatalf("err = %v, want an army-on-Sea error", err)
	}
	f["variants/Tiny/classes/processOrderBuilds.php"] = `<?php protected $countryUnits = array('Blue' => array('L' => 'Army'));`
	if _, err := Load(spec, memFiles(f)); err != nil {
		t.Fatalf("valid pre-build: %v", err)
	}
}
