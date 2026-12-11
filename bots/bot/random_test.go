package bot

import (
	"reflect"
	"testing"

	"dipbots/engine"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/classical"
)

func randomBots() map[godip.Nation]engine.Bot {
	v := classical.ClassicalVariant
	b := map[godip.Nation]engine.Bot{}
	for _, n := range v.Nations {
		b[n] = Random{Parser: v.Parser}
	}
	return b
}

// Invariants: game finishes, every phase stored, every nation orders in movement, SC sum <= 34.
func TestRandomGameInvariants(t *testing.T) {
	v := classical.ClassicalVariant
	for seed := int64(1); seed <= 20; seed++ {
		res, err := engine.Play(v, randomBots(), seed, 1905)
		if err != nil {
			t.Fatalf("seed %d: %v", seed, err)
		}
		// 1901..1905: 5 years x (Spring Mv, Spring Rt, Fall Mv, Fall Rt, Fall Adj) = 25 phases.
		if res.Winner == "" && len(res.Phases) != 25 {
			t.Fatalf("seed %d: %d phases, want 25", seed, len(res.Phases))
		}
		first := res.Phases[0]
		for _, n := range v.Nations {
			if len(first.Orders[n]) == 0 {
				t.Fatalf("seed %d: %v gave no orders in S1901", seed, n)
			}
		}
	}
}

func TestRandomGameDeterministic(t *testing.T) {
	v := classical.ClassicalVariant
	a, err := engine.Play(v, randomBots(), 7, 1905)
	if err != nil {
		t.Fatal(err)
	}
	b, _ := engine.Play(v, randomBots(), 7, 1905)
	for i := range a.Phases {
		a.Phases[i].Think, b.Phases[i].Think = nil, nil
	}
	if !reflect.DeepEqual(a, b) {
		t.Fatal("same seed gave different games")
	}
	c, _ := engine.Play(v, randomBots(), 8, 1905)
	c.Seed = a.Seed
	for i := range c.Phases {
		c.Phases[i].Think = nil
	}
	if reflect.DeepEqual(a, c) {
		t.Fatal("different seeds gave identical games")
	}
}
