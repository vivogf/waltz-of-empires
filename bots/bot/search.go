package bot

import (
	"math/rand"
	"sort"
	"strings"

	"dipbots/engine"

	"github.com/zond/godip"
	"github.com/zond/godip/state"
)

// Search is DumbBot plus sampling look-ahead in movement phases:
// draw Candidates own order sets from DumbBot, play each against the same Samples
// opponent order sets (also DumbBot), roll out Depth more movement phases with DumbBot
// for everyone, and keep the candidate with the best average score.
// Retreats and builds stay plain DumbBot.
type Search struct {
	D          *DumbBot
	Backup     godip.BackupRule
	Nations    []godip.Nation
	Candidates int
	Samples    int
	Depth      int
}

func (s *Search) Name() string { return "search" }

func (sb *Search) Orders(st *state.State, nat godip.Nation, rng *rand.Rand) []godip.Adjudicator {
	if st.Phase().Type() != godip.Movement {
		return sb.D.Orders(st, nat, rng)
	}
	evals := map[godip.Nation]*Eval{}
	for _, n := range sb.Nations {
		evals[n] = sb.D.Evaluate(st, n)
	}

	// Own candidates, duplicates dropped.
	var cands [][]godip.Adjudicator
	seen := map[string]bool{}
	for i := 0; i < sb.Candidates; i++ {
		c := sb.D.Sample(st, nat, evals[nat], rng)
		key := ordersKey(c)
		if !seen[key] {
			seen[key] = true
			cands = append(cands, c)
		}
	}
	if len(cands) == 1 {
		return cands[0]
	}

	// Opponent samples and rollout seeds are shared by all candidates (common random numbers),
	// so candidates are compared on the same futures, like a paired test instead of two samples.
	opp := make([][]godip.Adjudicator, sb.Samples)
	seeds := make([]int64, sb.Samples)
	for k := range opp {
		for _, n := range sb.Nations {
			if n != nat {
				opp[k] = append(opp[k], sb.D.Sample(st, n, evals[n], rng)...)
			}
		}
		seeds[k] = rng.Int63()
	}

	best, bestScore := 0, -1e18
	for ci, c := range cands {
		total := 0.
		for k := range opp {
			total += sb.rollout(st, nat, c, opp[k], seeds[k])
		}
		if total > bestScore {
			best, bestScore = ci, total
		}
	}
	return cands[best]
}

func (sb *Search) rollout(st *state.State, nat godip.Nation, mine, opp []godip.Adjudicator, seed int64) float64 {
	rng := rand.New(rand.NewSource(seed))
	s := engine.Clone(st, sb.Backup)
	all := map[godip.Province]godip.Adjudicator{}
	for _, o := range mine {
		all[o.Targets()[0]] = o
	}
	for _, o := range opp {
		all[o.Targets()[0]] = o
	}
	s.SetOrders(all)
	if err := s.Next(); err != nil {
		panic(err)
	}
	for moves := 0; moves < sb.Depth || s.Phase().Type() != godip.Movement; {
		if s.Phase().Type() == godip.Movement {
			moves++
		}
		all := map[godip.Province]godip.Adjudicator{}
		for _, n := range sb.Nations {
			for _, o := range sb.D.Orders(s, n, rng) {
				all[o.Targets()[0]] = o
			}
		}
		s.SetOrders(all)
		if err := s.Next(); err != nil {
			panic(err)
		}
	}
	return sb.score(s, nat)
}

// score = own SCs + up to 1 point for DumbBot's view of own unit positions.
func (sb *Search) score(s *state.State, nat godip.Nation) float64 {
	scs := 0.
	for _, n := range s.SupplyCenters() {
		if n == nat {
			scs++
		}
	}
	e := sb.D.Evaluate(s, nat)
	maxV := 0.
	for _, v := range e.Value {
		if v > maxV {
			maxV = v
		}
	}
	pos := 0.
	if maxV > 0 {
		mine := sb.D.myUnits(s.Units(), nat)
		for _, i := range mine {
			pos += e.Value[i] / maxV
		}
		pos /= float64(len(mine) + 1)
	}
	return scs + pos
}

func ordersKey(os []godip.Adjudicator) string {
	ks := make([]string, len(os))
	for i, o := range os {
		ks[i] = engine.OrderString(o)
	}
	sort.Strings(ks)
	return strings.Join(ks, ";")
}
