// Package engine runs Diplomacy games between bots on top of the godip adjudicator.
package engine

import (
	"fmt"
	"math/rand"
	"sort"
	"time"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
	"github.com/zond/godip/state"
	"github.com/zond/godip/variants/common"
)

// Bot picks orders for one nation in the current phase.
type Bot interface {
	Name() string
	Orders(s *state.State, nat godip.Nation, rng *rand.Rand) []godip.Adjudicator
}

// PhaseRecord is one stored phase of a game.
type PhaseRecord struct {
	Year   int
	Season godip.Season
	Type   godip.PhaseType
	Orders map[godip.Nation][]string
	SCs    map[godip.Nation]int
	// Seconds spent by each nation's bot choosing orders.
	Think map[godip.Nation]float64
}

// Result is the outcome of one game.
type Result struct {
	Seed    int64
	Winner  godip.Nation
	EndYear int
	SCs     map[godip.Nation]int
	Phases  []PhaseRecord
}

// SoS is the sum-of-squares score of one nation.
func (r Result) SoS(nat godip.Nation) float64 {
	if r.Winner != "" {
		if r.Winner == nat {
			return 1
		}
		return 0
	}
	sum := 0.0
	for _, n := range r.SCs {
		sum += float64(n * n)
	}
	if sum == 0 {
		return 0
	}
	n := float64(r.SCs[nat])
	return n * n / sum
}

// SCCounts counts supply centers per nation.
func SCCounts(s *state.State, nations []godip.Nation) map[godip.Nation]int {
	res := map[godip.Nation]int{}
	for _, n := range nations {
		res[n] = 0
	}
	for _, n := range s.SupplyCenters() {
		if n != "" {
			res[n]++
		}
	}
	return res
}

// OrderString renders an order as its parse bits.
func OrderString(o godip.Adjudicator) string {
	return fmt.Sprint(o.Type(), " ", o.Targets())
}

// Play runs one game until a solo or the end of maxYear.
func Play(v common.Variant, bots map[godip.Nation]Bot, seed int64, maxYear int) (Result, error) {
	s, err := v.Start()
	if err != nil {
		return Result{}, err
	}
	res := Result{Seed: seed}
	rngs := map[godip.Nation]*rand.Rand{}
	for i, n := range v.Nations {
		rngs[n] = rand.New(rand.NewSource(seed*1000 + int64(i)))
	}
	for {
		ph := s.Phase()
		if ph.Year() > maxYear {
			break
		}
		rec := PhaseRecord{Year: ph.Year(), Season: ph.Season(), Type: ph.Type(),
			Orders: map[godip.Nation][]string{}, Think: map[godip.Nation]float64{}}
		all := map[godip.Province]godip.Adjudicator{}
		for _, nat := range v.Nations {
			t0 := time.Now()
			ords := bots[nat].Orders(s, nat, rngs[nat])
			rec.Think[nat] = time.Since(t0).Seconds()
			for _, o := range ords {
				if got, err := o.Validate(s); err != nil || got != nat {
					return res, fmt.Errorf("%v %v: illegal order %v by %v: nation=%v err=%v", ph.Year(), ph.Season(), OrderString(o), nat, got, err)
				}
				src := o.Targets()[0]
				if _, dup := all[src]; dup {
					return res, fmt.Errorf("duplicate order for %v", src)
				}
				all[src] = o
				rec.Orders[nat] = append(rec.Orders[nat], OrderString(o))
			}
		}
		s.SetOrders(all)
		if err := s.Next(); err != nil {
			return res, err
		}
		rec.SCs = SCCounts(s, v.Nations)
		res.Phases = append(res.Phases, rec)
		total := 0
		for _, n := range rec.SCs {
			total += n
		}
		if total > len(s.Graph().AllSCs()) {
			return res, fmt.Errorf("SC sum %d > %d", total, len(s.Graph().AllSCs()))
		}
		if w := v.SoloWinner(s); w != "" {
			res.Winner = w
			break
		}
	}
	res.SCs = SCCounts(s, v.Nations)
	res.EndYear = s.Phase().Year()
	return res, nil
}

// SortedKeys returns option keys in a stable order so that games replay identically.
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

// Clone copies a state for look-ahead. It shares the graph, so use it within one goroutine.
func Clone(s *state.State, backup godip.BackupRule) *state.State {
	units, scs, dis, dislodgers, bounces, _ := s.Dump()
	u2 := make(map[godip.Province]godip.Unit, len(units))
	for k, v := range units {
		u2[k] = v
	}
	sc2 := make(map[godip.Province]godip.Nation, len(scs))
	for k, v := range scs {
		sc2[k] = v
	}
	d2 := make(map[godip.Province]godip.Unit, len(dis))
	for k, v := range dis {
		d2[k] = v
	}
	dl2 := make(map[godip.Province]godip.Province, len(dislodgers))
	for k, v := range dislodgers {
		dl2[k] = v
	}
	b2 := make(map[godip.Province]map[godip.Province]bool, len(bounces))
	for k, m := range bounces {
		mm := make(map[godip.Province]bool, len(m))
		for k2, v := range m {
			mm[k2] = v
		}
		b2[k] = mm
	}
	return state.New(s.Graph(), s.Phase(), backup, nil, nil).
		Load(u2, sc2, d2, dl2, b2, map[godip.Province]godip.Adjudicator{})
}
