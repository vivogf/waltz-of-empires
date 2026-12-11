package bot

import (
	"reflect"
	"testing"

	"dipbots/engine"

	"github.com/zond/godip"
	"github.com/zond/godip/variants/classical"
)

func dumbBots() map[godip.Nation]engine.Bot {
	v := classical.ClassicalVariant
	d := NewDumbBot(v.Graph())
	b := map[godip.Nation]engine.Bot{}
	for _, n := range v.Nations {
		b[n] = d
	}
	return b
}

// Engine.Play rejects any order that fails godip validation, so a clean run means all orders were legal.
func TestDumbBotGamesLegal(t *testing.T) {
	v := classical.ClassicalVariant
	for seed := int64(1); seed <= 20; seed++ {
		res, err := engine.Play(v, dumbBots(), seed, 1915)
		if err != nil {
			t.Fatalf("seed %d: %v", seed, err)
		}
		moves := 0
		for _, ph := range res.Phases[:1] {
			for _, os := range ph.Orders {
				moves += len(os)
			}
		}
		if moves != 22 {
			t.Fatalf("seed %d: %d orders in S1901, want 22", seed, moves)
		}
	}
}

func TestDumbBotDeterministic(t *testing.T) {
	v := classical.ClassicalVariant
	a, err := engine.Play(v, dumbBots(), 3, 1910)
	if err != nil {
		t.Fatal(err)
	}
	b, _ := engine.Play(v, dumbBots(), 3, 1910)
	for i := range a.Phases {
		a.Phases[i].Think, b.Phases[i].Think = nil, nil
	}
	if !reflect.DeepEqual(a, b) {
		t.Fatal("same seed gave different games")
	}
}
