// Package bot holds the product bots and the helpers they share.
package bot

import (
	"fmt"
	"math/rand"
	"sort"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
	"github.com/zond/godip/state"
)

// Bot picks orders for one nation in the current phase.
type Bot interface {
	Name() string
	Orders(s *state.State, nat godip.Nation, rng *rand.Rand) []godip.Adjudicator
}

// SortedKeys returns option keys in a stable order, because godip Options are maps.
func SortedKeys(o godip.Options) []godip.OptionValue {
	keys := make([]godip.OptionValue, 0, len(o))
	for k := range o {
		keys = append(keys, k)
	}
	sort.Slice(keys, func(i, j int) bool { return fmt.Sprint(keys[i]) < fmt.Sprint(keys[j]) })
	return keys
}

// AdjustmentBalance is builds allowed (>0) or disbands required (<0).
func AdjustmentBalance(s *state.State, nat godip.Nation) int {
	_, _, balance := orders.AdjustmentStatus(s, nat)
	return balance
}

// OptionPaths lists every order of a nation's godip Options tree (from
// Phase().Options(s, nation)) as parser tokens [src, type, args...]. The root keys are
// provinces; below them keys are walked in sorted order, FilteredOptionValue is unwrapped
// and the SrcProvince is moved to the front. Every path parses with the variant's parser.
func OptionPaths(o godip.Options) [][]string {
	var res [][]string
	var walk func(o godip.Options, prefix []godip.OptionValue)
	walk = func(o godip.Options, prefix []godip.OptionValue) {
		if len(o) == 0 {
			if len(prefix) > 0 {
				res = append(res, ParseBits(prefix))
			}
			return
		}
		for _, k := range SortedKeys(o) {
			val := k
			if f, ok := k.(godip.FilteredOptionValue); ok {
				val = f.Value
			}
			walk(o[k], append(prefix[:len(prefix):len(prefix)], val))
		}
	}
	for _, root := range SortedKeys(o) {
		walk(o[root], nil)
	}
	return res
}

// ParseBits moves the SrcProvince of an options path to the front: the parser wants
// [src, OrderType, args...], while the tree puts the source after the order type (moves,
// supports, convoys) or after the unit type (builds).
func ParseBits(path []godip.OptionValue) []string {
	var src string
	var rest []string
	for _, v := range path {
		if p, ok := v.(godip.SrcProvince); ok {
			src = string(p)
		} else {
			rest = append(rest, fmt.Sprint(v))
		}
	}
	return append([]string{src}, rest...)
}
