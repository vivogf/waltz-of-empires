package vdip

// Rule names a special rule a generated variant implements.
type Rule string

const (
	// RulePlain is the standard rules (classical phases, builds on owned home SCs).
	RulePlain Rule = ""
	// RuleBuildAnywhere: builds on any owned SC (vDiplomacy BuildAnywhere_* classes; godip Anywhere flag).
	RuleBuildAnywhere Rule = "buildAnywhere"
	// RuleBuildStart: the game starts with a build phase and no units (vDiplomacy processGame
	// "Builds first"); the pre-filled builds are exported as StartBuilds.
	RuleBuildStart Rule = "buildStart"
)

// Spec says how to convert one vDiplomacy variant folder.
type Spec struct {
	// ID is our variant id; generated packages live in core/variants/gen/<ID>/.
	ID     string
	Folder string
	// Generate is true for the converted maps; false for maps that ship godip's own
	// definition and are converted only to compare edge sets.
	Generate bool
	// Attribution is the credit line.
	Attribution string
	// Rule is the special rule of the variant.
	Rule Rule
	// CoastSuffix maps coast rows whose coast word is not a compass point to a suffix.
	CoastSuffix map[string]string
	// Classes lists every overridden class the converter accepts for this map (variant.php
	// variantClasses). Any other class is a rule the converter does not know.
	Classes []string
}

// Classes that only change drawing or the order screen (no game rule).
var uiClasses = []string{"OrderInterface", "adjudicatorPreGame", "drawMap", "panelGameBoard"}

func classes(extra ...string) []string { return append(append([]string(nil), uiClasses...), extra...) }

// Specs are all maps the converter knows, in our menu order.
var Specs = []Spec{
	{
		ID: "coldwar", Folder: "ColdWar",
		Attribution: "Cold War — variant by Firehawk & Safari; graph: godip coldwar (GPL-3.0); original vDiplomacy variants/ColdWar (AGPL-3.0).",
		Classes:     classes(),
	},
	{
		ID: "ancientmediterranean", Folder: "AncMed",
		Attribution: "Ancient Mediterranean — designed by Don Hessong; webDiplomacy adaptation by Oliver Auth, © 2011 Oliver Auth; graph: godip ancientmediterranean.",
		Classes:     classes(),
	},
	{
		ID: "civilwar", Folder: "Empire1on1", Generate: true, Rule: RuleBuildStart,
		Attribution: "Fall of the American Empire: Civil War! — by Emmanuele Ravaioli and Andrew Newell (adapted from a map by Vincent Maus); adaptation Emmanuele Ravaioli / Oliver Auth; graph from vDiplomacy variants/Empire1on1/install.php (AGPL-3.0).",
		// River coasts: the Missouri is Iowa's west border and the Mississippi its east
		// border; the Mississippi is the west border of Milwaukee (Wisconsin).
		CoastSuffix: map[string]string{
			"Iowa (Missouri Coast)":         "wc",
			"Iowa (Mississippi Coast)":      "ec",
			"Milwaukee (Mississippi Coast)": "wc",
		},
		Classes: classes("processGame", "processOrderBuilds"),
	},
	{
		ID: "wwii", Folder: "WWII", Generate: true,
		Attribution: "World War II — variant adapted by Synapse; graph from vDiplomacy variants/WWII/install.php (AGPL-3.0).",
		Classes:     classes(),
	},
	{
		ID: "southamerica4", Folder: "SouthAmerica4", Generate: true,
		Attribution: "South America (4 players) — designed by Joe Janbu; adaptation Oliver Auth, © 2010 Oliver Auth; vDiplomacy variants/SouthAmerica4/install.php (AGPL-3.0).",
		Classes:     classes(),
	},
	{
		ID: "treatyofverdun", Folder: "TreatyOfVerdun", Generate: true, Rule: RuleBuildAnywhere,
		Attribution: "843: Treaty of Verdun — by Milan Mach, © 2011 Milan Mach; vDiplomacy variants/TreatyOfVerdun/install.php (AGPL-3.0).",
		Classes:     classes("processOrderBuilds", "userOrderBuilds"),
	},
	{
		ID: "hundred", Folder: "Hundred",
		Attribution: "Hundred — designed by Andy Schwarz; adaptation Oliver Auth, © 2010 Oliver Auth; graph: godip hundred.",
		Classes:     classes("processOrderBuilds", "userOrderBuilds"),
	},
	{
		ID: "atlanticcolonies", Folder: "AtlanticColonies", Generate: true,
		Attribution: "Atlantic Colonies — by Safari; vDiplomacy variants/AtlanticColonies/install.php (AGPL-3.0).",
		Classes:     classes(),
	},
}

// GeneralAttribution is the general credit line for converted map data.
const GeneralAttribution = "Map data derived from vDiplomacy (github.com/Sleepcap/vDiplomacy, AGPL-3.0) as deployed on webdiplomacy.ru, and from godip (github.com/zond/godip, GPL-3.0)."

// SpecByID returns the spec with the given id.
func SpecByID(id string) (Spec, bool) {
	for _, s := range Specs {
		if s.ID == id {
			return s, true
		}
	}
	return Spec{}, false
}
