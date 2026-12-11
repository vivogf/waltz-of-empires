package main

import (
	"fmt"
	"math/rand"
	"reflect"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/classical"
	"greatpowers/core/bot/levels"
)

func TestProductSeatsAndLevels(t *testing.T) {
	v := classical.ClassicalVariant
	for _, level := range []string{"easy", "normal", "hard"} {
		for _, exp := range []string{"prod1v6", "prodaa"} {
			m, err := newMatch(exp, level, v, 1000000, 20, 10, 1)
			if err != nil {
				t.Fatal(err)
			}
			counts := map[godip.Nation]int{}
			for g := 0; g < 14; g++ {
				seats := m.seats(g)
				if len(seats) != 1 || seats[0] != v.Nations[g%7] {
					t.Fatalf("%s: game %d seats %v", exp, g, seats)
				}
				counts[seats[0]]++
				bots := m.botsFor(g)
				for _, n := range v.Nations {
					_, product := bots[n].(productBot)
					want := exp == "prodaa" || n == seats[0]
					if product != want || (product && bots[n].Name() != level) {
						t.Fatalf("%s %s: %s -> %T %s", exp, level, n, bots[n], bots[n].Name())
					}
				}
			}
			for _, n := range v.Nations {
				if counts[n] != 2 {
					t.Fatalf("%s: seat count %s = %d", exp, n, counts[n])
				}
			}
		}
	}
}

func TestProductUsesCoreDecisionSeed(t *testing.T) {
	v := classical.ClassicalVariant
	st, err := v.Start()
	if err != nil {
		t.Fatal(err)
	}
	for _, level := range []string{"easy", "normal", "hard"} {
		m, err := newMatch("prodaa", level, v, 123, 20, 10, 1)
		if err != nil {
			t.Fatal(err)
		}
		nat := v.Nations[1]
		b := m.botsFor(2)[nat]
		want := levels.New(level, v).Orders(st, nat, rand.New(rand.NewSource(levels.DecisionSeed(125, st.Phase(), nat, level))))
		key := func(os []godip.Adjudicator) string {
			return fmt.Sprint(os)
		}
		for _, seed := range []int64{1, 999} {
			got := b.Orders(st, nat, rand.New(rand.NewSource(seed)))
			if !reflect.DeepEqual(key(got), key(want)) {
				t.Fatalf("%s: bench does not match core decision", level)
			}
		}
	}
}

func TestRejectUnknownExperimentAndLevel(t *testing.T) {
	for _, tc := range [][2]string{{"typo", "normal"}, {"prod1v6", "typo"}, {"prodaa", "random"}} {
		if _, err := newMatch(tc[0], tc[1], classical.ClassicalVariant, 1, 20, 10, 1); err == nil {
			t.Fatalf("accepted %v", tc)
		}
	}
}
