// Package variants is the product's registry of playable maps: stable ids mapped to godip
// variants plus the metadata the app shows (menu order, rules text, attribution, year cap).
package variants

import (
	"sort"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/common"
)

// Entry is one registered variant.
type Entry struct {
	// ID is the stable id used across the JSON contract, saves and asset folders.
	ID      string
	Variant common.Variant
	// Order is the position in the map picker and in Variants().
	Order int
	// InPicker is false for maps that are reachable only from elsewhere (the tutorial map).
	InPicker bool
	// ModeOf names the base map when this entry reuses another map's art (classical modes).
	ModeOf string
	// Name and Rules are English; NameRu and RulesRu are the Russian texts.
	Name        string
	NameRu      string
	Rules       string
	RulesRu     string
	CreatedBy   string
	AdaptedBy   string
	Attribution string
	// LastYear is the year cap; after the last phase of this year the game ends in a draw.
	// Zero means start year + DefaultYearSpan.
	LastYear int
	// HomeTerritory optionally fixes the initial owner of non-SC land provinces for the
	// cosmetic control colouring. Nil means the default nearest-home-SC rule.
	HomeTerritory map[godip.Province]godip.Nation
}

// DefaultYearSpan is the number of years a game may last when a variant sets no LastYear.
const DefaultYearSpan = 30

func init() {
	sort.SliceStable(registry, func(i, j int) bool { return registry[i].Order < registry[j].Order })
}

// All returns every registered variant in menu order.
func All() []*Entry {
	return append([]*Entry(nil), registry...)
}

// Get returns the variant with the given id.
func Get(id string) (*Entry, bool) {
	for _, e := range registry {
		if e.ID == id {
			return e, true
		}
	}
	return nil, false
}

// EffectiveLastYear returns LastYear, or the start year plus DefaultYearSpan when unset.
func (e *Entry) EffectiveLastYear(startYear int) int {
	if e.LastYear != 0 {
		return e.LastYear
	}
	return startYear + DefaultYearSpan
}

// SortedNations returns the variant's nations sorted ascending.
func (e *Entry) SortedNations() []godip.Nation {
	ns := append([]godip.Nation(nil), e.Variant.Nations...)
	sort.Slice(ns, func(i, j int) bool { return ns[i] < ns[j] })
	return ns
}

// HasNation reports whether n plays in this variant.
func (e *Entry) HasNation(n godip.Nation) bool {
	for _, x := range e.Variant.Nations {
		if x == n {
			return true
		}
	}
	return false
}
