package main

import (
	"fmt"
	"math/rand"

	"dipbots/bot"
	"dipbots/engine"
	"github.com/zond/godip"
	"github.com/zond/godip/state"
	"github.com/zond/godip/variants/classical"
	"github.com/zond/godip/variants/common"
	product "greatpowers/core/bot"
	"greatpowers/core/bot/levels"
)

// productBot uses the same per-decision seed as the app, not the bench's running RNG.
type productBot struct {
	product.Bot
	seed  int64
	level string
}

func (b productBot) Orders(s *state.State, nat godip.Nation, _ *rand.Rand) []godip.Adjudicator {
	rng := rand.New(rand.NewSource(levels.DecisionSeed(b.seed, s.Phase(), nat, b.level)))
	return b.Bot.Orders(s, nat, rng)
}

type match struct {
	seats   func(int) []godip.Nation
	botsFor func(int) map[godip.Nation]engine.Bot
}

func newMatch(exp, level string, v common.Variant, seed0 int64, cand, samples, depth int) (match, error) {
	switch exp {
	case "1v6", "2v5", "aa", "dvr", "c1", "prod1v6", "prodaa":
	default:
		return match{}, fmt.Errorf("unknown experiment %q", exp)
	}
	if level != "easy" && level != "normal" && level != "hard" {
		return match{}, fmt.Errorf("unknown product level %q", level)
	}
	nats := v.Nations
	if exp == "prodaa" {
		return match{
			seats: func(g int) []godip.Nation { return []godip.Nation{nats[g%len(nats)]} },
			botsFor: func(g int) map[godip.Nation]engine.Bot {
				b := map[godip.Nation]engine.Bot{}
				for _, n := range nats {
					b[n] = productBot{Bot: levels.New(level, v), seed: seed0 + int64(g), level: level}
				}
				return b
			},
		}, nil
	}
	dumb := bot.NewDumbBot(v.Graph())
	search := &bot.Search{D: dumb, Backup: classical.BackupRule, Nations: nats,
		Candidates: cand, Samples: samples, Depth: depth}
	if exp == "c1" {
		search.Candidates = 1
	}
	var pairs [][2]int
	for i := range nats {
		for j := range nats {
			if i != j {
				pairs = append(pairs, [2]int{i, j})
			}
		}
	}
	seats := func(g int) []godip.Nation {
		if exp == "2v5" {
			p := pairs[g%len(pairs)]
			return []godip.Nation{nats[p[0]], nats[p[1]]}
		}
		// A/A also labels one rotating seat for the summary metric.
		return []godip.Nation{nats[g%len(nats)]}
	}
	botsFor := func(g int) map[godip.Nation]engine.Bot {
		test := map[godip.Nation]bool{}
		for _, n := range seats(g) {
			test[n] = true
		}
		b := map[godip.Nation]engine.Bot{}
		for _, n := range nats {
			switch {
			case exp == "prodaa" || exp == "prod1v6" && test[n]:
				b[n] = productBot{Bot: levels.New(level, v), seed: seed0 + int64(g), level: level}
			case exp == "aa":
				b[n] = dumb
			case exp == "dvr" && test[n]:
				b[n] = dumb
			case exp == "dvr":
				b[n] = bot.Random{Parser: v.Parser}
			case test[n] && exp != "prod1v6":
				b[n] = search
			default:
				b[n] = dumb
			}
		}
		return b
	}
	return match{seats: seats, botsFor: botsFor}, nil
}
