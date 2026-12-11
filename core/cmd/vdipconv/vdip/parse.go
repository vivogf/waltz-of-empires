package vdip

import (
	"fmt"
	"html"
	"regexp"
	"sort"
	"strings"
)

// Territory is one row of $territoryRawData.
type Territory struct {
	// Name is the exact PHP string value; borders and start units refer to it.
	Name string
	// Type is Sea, Coast or Land.
	Type string
	SC   bool
	// Owner is the initial country (a $countries entry) or "" for neutral.
	Owner string
	// Parent is the parent territory name of a coast row "X (North Coast)", else "".
	Parent string
	// Coast is the coast word of a coast row ("North", "Mississippi"), else "".
	Coast string
	// Deleted marks a "… (deleted)" placeholder row; it must have no borders.
	Deleted bool
}

// Border is one row of $bordersRawData: fleets and armies pass in both directions.
type Border struct {
	A, B           string
	Fleets, Armies bool
}

// Unit is a unit of a country at a territory (start units, pre-filled builds).
type Unit struct {
	Country   string
	Territory string
	Type      string // Army or Fleet
}

// Map is everything the converter reads from one vDiplomacy variant folder.
type Map struct {
	Folder   string
	FullName string
	Author   string
	Adapter  string
	// Countries in vDiplomacy order (country id = index + 1).
	Countries []string
	// SoloSCs is supplyCenterTarget, or floor(SCs/2)+1 when the variant sets none (vDiplomacy default).
	SoloSCs   int
	StartYear int
	// Layout is the territory row layout: "countryID" (owner index 4th) or "country" (owner name last).
	Layout      string
	Territories []Territory
	Borders     []Border
	// StartUnits from classes/adjudicatorPreGame.php $countryUnits, in source order.
	StartUnits []Unit
	// PreBuilds from classes/processOrderBuilds.php $countryUnits (first-turn builds), in source order.
	PreBuilds []Unit
	// VariantClasses are the overridden class names from variant.php, sorted.
	VariantClasses []string
}

var (
	coastRe   = regexp.MustCompile(`^(.+) \((.+) Coast\)$`)
	deletedRe = regexp.MustCompile(`^.+ \(deleted\)$`)
	turn2Re   = regexp.MustCompile(`floor\(\s*\$turn\s*/\s*2\s*\)\s*\+\s*(\d+)`)
	turn5Re   = regexp.MustCompile(`\$turn\s*\*\s*5\s*\)\s*\+\s*(\d+)`)
)

// Files reads a file of the vDiplomacy repository by its path from the repository root.
type Files func(path string) ([]byte, error)

// FolderPath returns the path of a file inside a variant folder.
func FolderPath(folder, file string) string { return "variants/" + folder + "/" + file }

// ParseMap reads variant.php, install.php and the class files of one variant folder.
func ParseMap(folder string, read Files) (*Map, error) {
	m := &Map{Folder: folder}
	vsrc, err := read(FolderPath(folder, "variant.php"))
	if err != nil {
		return nil, err
	}
	if err := m.parseVariant(string(vsrc)); err != nil {
		return nil, fmt.Errorf("%s: %v", FolderPath(folder, "variant.php"), err)
	}
	isrc, err := read(FolderPath(folder, "install.php"))
	if err != nil {
		return nil, err
	}
	if err := m.parseInstall(string(isrc)); err != nil {
		return nil, fmt.Errorf("%s: %v", FolderPath(folder, "install.php"), err)
	}
	if m.SoloSCs == 0 {
		n := 0
		for _, t := range m.Territories {
			if t.SC {
				n++
			}
		}
		m.SoloSCs = n/2 + 1
	}
	if m.hasClass("adjudicatorPreGame") {
		p := FolderPath(folder, "classes/adjudicatorPreGame.php")
		src, err := read(p)
		if err != nil {
			return nil, err
		}
		if m.StartUnits, err = m.parseCountryUnits(string(src), true); err != nil {
			return nil, fmt.Errorf("%s: %v", p, err)
		}
	} else {
		return nil, fmt.Errorf("%s: no adjudicatorPreGame class, start units unknown", folder)
	}
	if m.hasClass("processOrderBuilds") {
		p := FolderPath(folder, "classes/processOrderBuilds.php")
		src, err := read(p)
		if err != nil {
			return nil, err
		}
		if m.PreBuilds, err = m.parseCountryUnits(string(src), false); err != nil {
			return nil, fmt.Errorf("%s: %v", p, err)
		}
	}
	return m, nil
}

func (m *Map) hasClass(name string) bool {
	for _, c := range m.VariantClasses {
		if c == name {
			return true
		}
	}
	return false
}

func (m *Map) parseVariant(src string) error {
	f, err := parsePHP(src)
	if err != nil {
		return err
	}
	for _, field := range []struct {
		name string
		dst  *string
	}{{"fullName", &m.FullName}, {"author", &m.Author}, {"adapter", &m.Adapter}} {
		v, ok, err := f.assigned(field.name)
		if err != nil {
			return err
		}
		if ok {
			*field.dst = v.str
		}
	}
	if m.FullName == "" {
		return fmt.Errorf("no $fullName")
	}
	c, ok, err := f.assigned("countries")
	if err != nil || !ok || !c.isArray || len(c.items) == 0 {
		return fmt.Errorf("no $countries array (%v)", err)
	}
	for _, it := range c.items {
		if it.key != nil || it.val.isArray {
			return fmt.Errorf("$countries: want a plain list")
		}
		m.Countries = append(m.Countries, it.val.str)
	}
	if v, ok, err := f.thisAssigned("supplyCenterTarget"); err != nil {
		return err
	} else if ok {
		if !v.isNum || v.num <= 0 {
			return fmt.Errorf("supplyCenterTarget %q", v.str)
		}
		m.SoloSCs = v.num
	}
	seen := map[string]bool{}
	for _, kv := range f.thisIndexed("variantClasses") {
		if !seen[kv[0]] {
			seen[kv[0]] = true
			m.VariantClasses = append(m.VariantClasses, kv[0])
		}
	}
	sort.Strings(m.VariantClasses)
	// The PHP turnAsDate comes before turnAsDateJS, so the first match is the PHP one.
	if mm := turn2Re.FindStringSubmatch(src); mm != nil {
		fmt.Sscan(mm[1], &m.StartYear)
	} else if mm := turn5Re.FindStringSubmatch(src); mm != nil {
		fmt.Sscan(mm[1], &m.StartYear)
	} else {
		return fmt.Errorf("turnAsDate: start year not found")
	}
	return nil
}

func (m *Map) countryIndex(name string) int {
	for i, c := range m.Countries {
		if c == name {
			return i
		}
	}
	return -1
}

func (m *Map) parseInstall(src string) error {
	f, err := parsePHP(src)
	if err != nil {
		return err
	}
	vars, ok := f.listVars("territoryRawRow")
	if !ok {
		return fmt.Errorf("no list(...)=$territoryRawRow")
	}
	col := map[string]int{}
	for i, v := range vars {
		col[v] = i
	}
	for _, need := range []string{"name", "type", "supply"} {
		if _, ok := col[need]; !ok {
			return fmt.Errorf("territory row layout %v has no $%s", vars, need)
		}
	}
	ownerCol, byName := 0, false
	if i, ok := col["countryID"]; ok {
		ownerCol, m.Layout = i, "countryID"
	} else if i, ok := col["country"]; ok {
		ownerCol, byName, m.Layout = i, true, "country"
	} else {
		return fmt.Errorf("territory row layout %v has no owner column", vars)
	}
	rows, ok, err := f.assigned("territoryRawData")
	if err != nil || !ok || !rows.isArray {
		return fmt.Errorf("no $territoryRawData array (%v)", err)
	}
	byNameIdx := map[string]int{}
	for ri, it := range rows.items {
		r := it.val
		if !r.isArray || len(r.items) != len(vars) {
			return fmt.Errorf("territory row %d: want %d columns", ri+1, len(vars))
		}
		cell := func(i int) phpValue { return r.items[i].val }
		t := Territory{Name: cell(col["name"]).str, Type: cell(col["type"]).str}
		switch cell(col["supply"]).str {
		case "Yes":
			t.SC = true
		case "No":
		default:
			return fmt.Errorf("territory %q: supply %q", t.Name, cell(col["supply"]).str)
		}
		switch t.Type {
		case "Sea", "Coast", "Land":
		default:
			return fmt.Errorf("territory %q: type %q", t.Name, t.Type)
		}
		ov := cell(ownerCol)
		if byName {
			if ov.str != "Neutral" {
				if m.countryIndex(ov.str) < 0 {
					return fmt.Errorf("territory %q: unknown country %q", t.Name, ov.str)
				}
				t.Owner = ov.str
			}
		} else {
			if !ov.isNum || ov.num < 0 || ov.num > len(m.Countries) {
				return fmt.Errorf("territory %q: country id %q", t.Name, ov.str)
			}
			if ov.num > 0 {
				t.Owner = m.Countries[ov.num-1]
			}
		}
		if _, dup := byNameIdx[t.Name]; dup {
			return fmt.Errorf("duplicate territory %q", t.Name)
		}
		if deletedRe.MatchString(t.Name) {
			t.Deleted = true
		} else if mm := coastRe.FindStringSubmatch(t.Name); mm != nil {
			// vDiplomacy links a coast row to its parent only when the parent came first.
			pi, ok := byNameIdx[mm[1]]
			if !ok {
				return fmt.Errorf("coast %q before its parent", t.Name)
			}
			if m.Territories[pi].Parent != "" {
				return fmt.Errorf("coast %q of a coast", t.Name)
			}
			if m.Territories[pi].Type == "Sea" {
				return fmt.Errorf("coast %q of the Sea territory %q", t.Name, mm[1])
			}
			t.Parent, t.Coast = mm[1], mm[2]
			if t.SC {
				return fmt.Errorf("coast %q is a supply centre", t.Name)
			}
		}
		byNameIdx[t.Name] = len(m.Territories)
		m.Territories = append(m.Territories, t)
	}
	hasCoasts := map[string]bool{}
	for _, t := range m.Territories {
		if t.Parent != "" {
			hasCoasts[t.Parent] = true
		}
	}
	brows, ok, err := f.assigned("bordersRawData")
	if err != nil || !ok || !brows.isArray {
		return fmt.Errorf("no $bordersRawData array (%v)", err)
	}
	for ri, it := range brows.items {
		r := it.val
		if !r.isArray || len(r.items) != 4 {
			return fmt.Errorf("border row %d: want 4 columns", ri+1)
		}
		b := Border{A: r.items[0].val.str, B: r.items[1].val.str}
		for i, dst := range []*bool{&b.Fleets, &b.Armies} {
			switch r.items[2+i].val.str {
			case "Yes":
				*dst = true
			case "No":
			default:
				return fmt.Errorf("border %q-%q: flag %q", b.A, b.B, r.items[2+i].val.str)
			}
		}
		for _, n := range []string{b.A, b.B} {
			i, ok := byNameIdx[n]
			if !ok {
				return fmt.Errorf("border %q-%q: unknown territory %q", b.A, b.B, n)
			}
			if m.Territories[i].Deleted {
				return fmt.Errorf("border %q-%q: deleted territory %q", b.A, b.B, n)
			}
		}
		if b.A == b.B {
			return fmt.Errorf("border %q with itself", b.A)
		}
		if !b.Fleets && !b.Armies {
			return fmt.Errorf("border %q-%q: neither fleets nor armies pass", b.A, b.B)
		}
		for _, n := range []string{b.A, b.B} {
			t := m.Territories[byNameIdx[n]]
			if b.Armies {
				if t.Parent != "" {
					return fmt.Errorf("army border %q-%q touches the coast row %q", b.A, b.B, n)
				}
				if t.Type == "Sea" {
					return fmt.Errorf("army border %q-%q touches the Sea %q", b.A, b.B, n)
				}
			}
			if b.Fleets {
				if hasCoasts[n] {
					return fmt.Errorf("fleet border %q-%q touches %q, which has coast rows (name the coast)", b.A, b.B, n)
				}
				if t.Type == "Land" {
					return fmt.Errorf("fleet border %q-%q touches the Land territory %q", b.A, b.B, n)
				}
			}
		}
		m.Borders = append(m.Borders, b)
	}
	return nil
}

// parseCountryUnits reads `$countryUnits = array('Country' => array('Territory' => 'Army'|'Fleet', …), …)`.
// For the pre-game adjudicator an empty assignUnits() override means "no start units".
func (m *Map) parseCountryUnits(src string, preGame bool) ([]Unit, error) {
	f, err := parsePHP(src)
	if err != nil {
		return nil, err
	}
	v, ok, err := f.assigned("countryUnits")
	if err != nil {
		return nil, err
	}
	if !ok {
		// Build classes without $countryUnits (build anywhere) pre-fill nothing.
		if !preGame || f.hasEmptyMethod("assignUnits") {
			return nil, nil
		}
		return nil, fmt.Errorf("no $countryUnits")
	}
	known := map[string]Territory{}
	hasCoasts := map[string]bool{}
	for _, t := range m.Territories {
		known[t.Name] = t
		if t.Parent != "" {
			hasCoasts[t.Parent] = true
		}
	}
	var res []Unit
	for _, c := range v.items {
		if c.key == nil || !c.val.isArray {
			return nil, fmt.Errorf("$countryUnits: want 'Country' => array(...)")
		}
		country := c.key.str
		if m.countryIndex(country) < 0 {
			return nil, fmt.Errorf("$countryUnits: unknown country %q", country)
		}
		for _, u := range c.val.items {
			if u.key == nil {
				return nil, fmt.Errorf("$countryUnits[%s]: want 'Territory' => 'Type'", country)
			}
			t, ok := known[u.key.str]
			if !ok || t.Deleted {
				return nil, fmt.Errorf("$countryUnits[%s]: unknown territory %q", country, u.key.str)
			}
			switch u.val.str {
			case "Army":
				if t.Type == "Sea" || t.Parent != "" {
					return nil, fmt.Errorf("$countryUnits[%s]: army on the %s row %q", country, rowKind(t), t.Name)
				}
			case "Fleet":
				if hasCoasts[t.Name] {
					return nil, fmt.Errorf("$countryUnits[%s]: fleet on %q, which has coast rows (name the coast)", country, t.Name)
				}
				if t.Type == "Land" {
					return nil, fmt.Errorf("$countryUnits[%s]: fleet on the Land row %q", country, t.Name)
				}
			default:
				return nil, fmt.Errorf("$countryUnits[%s]: unit type %q", country, u.val.str)
			}
			res = append(res, Unit{Country: country, Territory: t.Name, Type: u.val.str})
		}
	}
	return res, nil
}

func rowKind(t Territory) string {
	if t.Parent != "" {
		return "coast"
	}
	return t.Type
}

// DisplayName turns a PHP territory name into display text: HTML entities decoded, PHP
// backslashes dropped ("Drake\'s Passage" → "Drake's Passage").
func DisplayName(name string) string {
	return html.UnescapeString(strings.ReplaceAll(name, `\`, ""))
}
