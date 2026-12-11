// Package levels shares product bot construction and decision seeds with the bench.
package levels

import (
	"fmt"
	"hash/fnv"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/common"
	"greatpowers/core/bot"
	"greatpowers/core/bot/heuristic"
	"greatpowers/core/bot/random"
	"greatpowers/core/bot/search"
)

// New returns the product bot for level, defaulting to normal.
func New(level string, v common.Variant) bot.Bot {
	switch level {
	case "random":
		return random.Random{Parser: v.Parser}
	case "easy":
		return heuristic.Easy(v.Parser)
	case "hard":
		return search.Hard(v)
	default:
		return heuristic.Normal(v.Parser)
	}
}

// DecisionSeed derives a seed from every part of a bot decision, without running RNG state.
func DecisionSeed(gameSeed int64, ph godip.Phase, nat godip.Nation, level string) int64 {
	h := fnv.New64a()
	fmt.Fprintf(h, "%d|%d|%s|%s|%s|%s", gameSeed, ph.Year(), ph.Season(), ph.Type(), nat, level)
	return int64(h.Sum64())
}
