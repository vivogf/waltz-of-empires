package random

import (
	"fmt"
	"math/rand"
	"reflect"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/classical"
	"github.com/zond/godip/variants/common"
	"github.com/zond/godip/variants/pure"
)

type phaseLog struct {
	Label  string
	Orders map[godip.Nation][]string
}

// play runs random bots until the end of maxYear or a solo. Every order must validate for its nation.
func play(t *testing.T, v common.Variant, seed int64, maxYear int) []phaseLog {
	t.Helper()
	s, err := v.Start()
	if err != nil {
		t.Fatal(err)
	}
	b := Random{Parser: v.Parser}
	var log []phaseLog
	for s.Phase().Year() <= maxYear {
		ph := s.Phase()
		rec := phaseLog{Label: fmt.Sprint(ph.Year(), ph.Season(), ph.Type()), Orders: map[godip.Nation][]string{}}
		all := map[godip.Province]godip.Adjudicator{}
		for i, nat := range v.Nations {
			rng := rand.New(rand.NewSource(seed*1000 + int64(i)*7919 + int64(len(log))))
			for _, o := range b.Orders(s, nat, rng) {
				if got, err := o.Validate(s); err != nil || got != nat {
					t.Fatalf("seed %d %s: illegal order %v %v by %v: %v %v", seed, rec.Label, o.Type(), o.Targets(), nat, got, err)
				}
				src := o.Targets()[0]
				if _, dup := all[src]; dup {
					t.Fatalf("duplicate order for %v", src)
				}
				all[src] = o
				rec.Orders[nat] = append(rec.Orders[nat], fmt.Sprint(o.Type(), o.Targets()))
			}
		}
		s.SetOrders(all)
		if err := s.Next(); err != nil {
			t.Fatal(err)
		}
		log = append(log, rec)
		if v.SoloWinner(s) != "" {
			break
		}
	}
	return log
}

func TestRandomClassicalInvariants(t *testing.T) {
	v := classical.ClassicalVariant
	for seed := int64(1); seed <= 10; seed++ {
		log := play(t, v, seed, 1905)
		if len(log) != 25 {
			t.Fatalf("seed %d: %d phases, want 25", seed, len(log))
		}
		for _, n := range v.Nations {
			if len(log[0].Orders[n]) == 0 {
				t.Fatalf("seed %d: %v gave no orders in S1901", seed, n)
			}
		}
	}
}

func TestRandomPureRuns(t *testing.T) {
	for seed := int64(1); seed <= 5; seed++ {
		if log := play(t, pure.PureVariant, seed, 1910); len(log) == 0 {
			t.Fatalf("seed %d: no phases", seed)
		}
	}
}

func TestRandomDeterministic(t *testing.T) {
	v := classical.ClassicalVariant
	a := play(t, v, 7, 1904)
	b := play(t, v, 7, 1904)
	if !reflect.DeepEqual(a, b) {
		t.Fatal("same seed gave different games")
	}
	if c := play(t, v, 8, 1904); reflect.DeepEqual(a, c) {
		t.Fatal("different seeds gave identical games")
	}
}
