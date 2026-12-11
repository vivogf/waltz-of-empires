// Package bot holds Diplomacy bots.
package bot

import (
	"fmt"
	"math/rand"

	"dipbots/engine"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
	"github.com/zond/godip/state"
)

// Random picks a uniformly random legal order for each unit by walking godip's options tree.
type Random struct {
	Parser orders.Parser
}

func (Random) Name() string { return "random" }

func (r Random) Orders(s *state.State, nat godip.Nation, rng *rand.Rand) []godip.Adjudicator {
	opts := s.Phase().Options(s, nat)
	provs := engine.SortedKeys(opts)
	if s.Phase().Type() == godip.Adjustment {
		limit := engine.AdjustmentBalance(s, nat)
		if limit < 0 {
			limit = -limit
		}
		rng.Shuffle(len(provs), func(i, j int) { provs[i], provs[j] = provs[j], provs[i] })
		if len(provs) > limit {
			provs = provs[:limit]
		}
	}
	var res []godip.Adjudicator
	for _, p := range provs {
		parse := toParseBits(walk(opts[p], rng))
		o, err := r.Parser.Parse(parse)
		if err != nil {
			panic(fmt.Sprint(parse, err))
		}
		res = append(res, o)
	}
	return res
}

// toParseBits moves the SrcProvince to the front: the parser wants [src, OrderType, args...].
// The tree puts it after the OrderType for moves and after the UnitType for builds.
func toParseBits(path []godip.OptionValue) []string {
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

func walk(o godip.Options, rng *rand.Rand) []godip.OptionValue {
	var bits []godip.OptionValue
	for len(o) > 0 {
		keys := engine.SortedKeys(o)
		k := keys[rng.Intn(len(keys))]
		val := k
		if f, ok := k.(godip.FilteredOptionValue); ok {
			val = f.Value
		}
		bits = append(bits, val)
		o = o[k]
	}
	return bits
}
