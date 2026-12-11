// Package random is a bot that picks a uniformly random legal order for each unit.
package random

import (
	"fmt"
	"math/rand"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
	"github.com/zond/godip/state"

	"greatpowers/core/bot"
)

// Random walks godip's options tree with random choices.
type Random struct {
	Parser orders.Parser
}

var _ bot.Bot = Random{}

func (Random) Name() string { return "random" }

func (r Random) Orders(s *state.State, nat godip.Nation, rng *rand.Rand) []godip.Adjudicator {
	opts := s.Phase().Options(s, nat)
	provs := bot.SortedKeys(opts)
	if s.Phase().Type() == godip.Adjustment {
		limit := bot.AdjustmentBalance(s, nat)
		if limit < 0 {
			limit = -limit
		}
		rng.Shuffle(len(provs), func(i, j int) { provs[i], provs[j] = provs[j], provs[i] })
		// Coasts of one province (stp/nc, stp/sc) are separate keys but allow one build.
		seen := map[godip.Province]bool{}
		var distinct []godip.OptionValue
		for _, p := range provs {
			base := godip.Province(fmt.Sprint(p)).Super()
			if !seen[base] {
				seen[base] = true
				distinct = append(distinct, p)
			}
		}
		provs = distinct
		if len(provs) > limit {
			provs = provs[:limit]
		}
	}
	var res []godip.Adjudicator
	for _, p := range provs {
		parse := ToParseBits(walk(opts[p], rng))
		o, err := r.Parser.Parse(parse)
		if err != nil {
			panic(fmt.Sprint(parse, err))
		}
		res = append(res, o)
	}
	return res
}

// ToParseBits moves the SrcProvince to the front: the parser wants [src, OrderType, args...].
// The tree puts it after the OrderType for moves and after the UnitType for builds.
func ToParseBits(path []godip.OptionValue) []string {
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
		keys := bot.SortedKeys(o)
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
