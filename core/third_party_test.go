package core_test

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// VAL-VAR-039: THIRD_PARTY.md has one "Map graphs" row per shipped variant whose source,
// licence, authors and attribution agree with Variants(). The rows between the markers are
// rendered from Variants(); `go test . -run TestThirdPartyCreditsEveryMap -update` rewrites them.

const (
	godipCommit = "cd244421928227a806808b51848ad290f88017fc"
	vdipCommit  = "72c81f0dd73bedccc11f13a750dfcc62f580549a"
	mapsBegin   = "<!-- map-graphs:begin (generated from Variants() by core TestThirdPartyCreditsEveryMap) -->"
	mapsEnd     = "<!-- map-graphs:end -->"
)

// mapSources records where each registered graph is defined.
var mapSources = map[string]struct{ godipPkg, vdipFolder, localFile string }{
	"classical":            {godipPkg: "classical"},
	"classical-fva":        {godipPkg: "franceaustria"},
	"classical-gvi":        {godipPkg: "italygermany"},
	"coldwar":              {godipPkg: "coldwar"},
	"ancientmediterranean": {godipPkg: "ancientmediterranean"},
	"civilwar":             {vdipFolder: "Empire1on1"},
	"wwii":                 {vdipFolder: "WWII"},
	"southamerica4":        {vdipFolder: "SouthAmerica4"},
	"northseawars":         {godipPkg: "northseawars"},
	"treatyofverdun":       {vdipFolder: "TreatyOfVerdun"},
	"hundred":              {godipPkg: "hundred"},
	"atlanticcolonies":     {vdipFolder: "AtlanticColonies"},
	"veyrnel":              {localFile: "core/variants/veyrnel/data.go"},
	"pure":                 {godipPkg: "pure"},
	"sengoku8":             {godipPkg: "sengoku"},
}

func mapGraphRows(t *testing.T) string {
	t.Helper()
	byID, ids := variantsByID(t)
	var b strings.Builder
	b.WriteString("| Variant | Map | Version | Licence | Source | Created by | Adapted by | Attribution |\n")
	b.WriteString("|---|---|---|---|---|---|---|---|\n")
	for _, id := range ids {
		e, src := byID[id], mapSources[id]
		var version, licence, url string
		switch {
		case src.godipPkg != "":
			version, licence = "godip `"+godipCommit[:7]+"`", "GPL-3.0"
			url = "https://github.com/zond/godip/tree/" + godipCommit + "/variants/" + src.godipPkg
		case src.vdipFolder != "":
			version, licence = "vDiplomacy `"+vdipCommit+"`", "AGPL-3.0-or-later"
			url = "https://github.com/Sleepcap/vDiplomacy/blob/" + vdipCommit + "/variants/" + src.vdipFolder + "/install.php"
		case src.localFile != "":
			version, licence = "Waltz of Empires", "GPL-3.0"
			url = "[Graph source](" + src.localFile + ") · https://github.com/vivogf/waltz-of-empires"
		default:
			t.Fatalf("%s: no source in mapSources", id)
		}
		fmt.Fprintf(&b, "| `%s` | %s | %s | %s | %s | %s | %s | %s |\n", id, e["name"], version, licence, url,
			e["createdBy"], e["adaptedBy"], e["attribution"])
	}
	return b.String()
}

func TestThirdPartyCreditsEveryMap(t *testing.T) {
	path := filepath.Join("..", "THIRD_PARTY.md")
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	doc := string(raw)
	i, j := strings.Index(doc, mapsBegin), strings.Index(doc, mapsEnd)
	if i < 0 || j < i {
		t.Fatalf("%s: no map-graphs markers", path)
	}
	rows := mapGraphRows(t)
	if *update {
		doc = doc[:i+len(mapsBegin)] + "\n" + rows + doc[j:]
		if err := os.WriteFile(path, []byte(doc), 0o644); err != nil {
			t.Fatal(err)
		}
		return
	}
	if got := strings.TrimSpace(doc[i+len(mapsBegin) : j]); got != strings.TrimSpace(rows) {
		t.Fatalf("THIRD_PARTY.md map rows disagree with Variants() (run `go test . -run TestThirdPartyCreditsEveryMap -update`)")
	}
	// Spell out the agreement per variant, as VAL-VAR-039 reads it.
	byID, ids := variantsByID(t)
	if len(ids) != len(mapSources) {
		t.Fatalf("%d variants", len(ids))
	}
	for _, id := range ids {
		var row string
		for _, line := range strings.Split(doc, "\n") {
			if strings.HasPrefix(line, "| `"+id+"` |") {
				row = line
			}
		}
		e := byID[id]
		licence := "| GPL-3.0 |"
		if isConverted(id) {
			licence = "| AGPL-3.0-or-later |"
		}
		for _, want := range []string{licence, "| " + e["createdBy"].(string) + " |", "| " + e["adaptedBy"].(string) + " |", e["attribution"].(string), "https://"} {
			if !strings.Contains(row, want) {
				t.Errorf("%s: THIRD_PARTY.md row lacks %q", id, want)
			}
		}
		if src := mapSources[id].localFile; src != "" && !strings.Contains(row, "("+src+")") {
			t.Errorf("%s: row lacks the graph source %s", id, src)
		}
		if isConverted(id) && !strings.Contains(row, vdipCommit) {
			t.Errorf("%s: row lacks the pinned vDiplomacy commit", id)
		}
	}
}
