package engine

import (
	"reflect"
	"testing"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
	"github.com/zond/godip/variants/classical"
)

// A clone must adjudicate exactly like the original and must not touch it.
func TestCloneAdjudicatesSame(t *testing.T) {
	v := classical.ClassicalVariant
	a, _ := v.Start()
	b := Clone(a, classical.BackupRule)
	ords := func() map[godip.Province]godip.Adjudicator {
		return map[godip.Province]godip.Adjudicator{
			"par": orders.Move("par", "bur"), "mun": orders.Move("mun", "bur"),
			"mar": orders.SupportMove("mar", "par", "bur"), "bre": orders.Move("bre", "mid"),
		}
	}
	b.SetOrders(ords())
	if err := b.Next(); err != nil {
		t.Fatal(err)
	}
	if _, _, ok := a.Unit("bur"); ok {
		t.Fatal("clone changed the original")
	}
	a.SetOrders(ords())
	if err := a.Next(); err != nil {
		t.Fatal(err)
	}
	if !reflect.DeepEqual(a.Units(), b.Units()) || !reflect.DeepEqual(a.Dislodgeds(), b.Dislodgeds()) {
		t.Fatal("clone adjudicated differently")
	}
	if u, _, ok := a.Unit("bur"); !ok || u.Nation != godip.France {
		t.Fatalf("expected French army in bur, got %v %v", u, ok)
	}
}
