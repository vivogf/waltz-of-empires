package main

import (
	"fmt"

	"github.com/zond/godip/variants/common"
	"greatpowers/core/variants"
)

// Non-classical games use only product bots: research search clones are classical-only.
func selectVariant(exp, id string, year int) (common.Variant, int, error) {
	e, ok := variants.Get(id)
	if !ok {
		return common.Variant{}, 0, fmt.Errorf("unknown variant %q", id)
	}
	if id != "classical" && exp != "prodaa" {
		return common.Variant{}, 0, fmt.Errorf("non-classical variants require prodaa")
	}
	s, err := e.Variant.Start()
	if err != nil {
		return common.Variant{}, 0, err
	}
	if year == 0 {
		year = e.EffectiveLastYear(s.Phase().Year())
		if id == "classical" {
			year = 1915
		}
	}
	if year < s.Phase().Year() {
		return common.Variant{}, 0, fmt.Errorf("maxyear %d precedes start year %d", year, s.Phase().Year())
	}
	return e.Variant, year, nil
}
