package variants

import "testing"

func TestRegistryIDsUniqueAndOrdered(t *testing.T) {
	seen := map[string]bool{}
	prev := -1
	for _, e := range All() {
		if seen[e.ID] {
			t.Fatalf("duplicate id %q", e.ID)
		}
		seen[e.ID] = true
		if e.Order <= prev {
			t.Fatalf("%s: order %d not after %d", e.ID, e.Order, prev)
		}
		prev = e.Order
		if e.Rules == "" || e.RulesRu == "" || e.Attribution == "" || e.Name == "" || e.NameRu == "" || e.CreatedBy == "" || e.AdaptedBy == "" {
			t.Fatalf("%s: missing metadata", e.ID)
		}
	}
	if len(seen) != 15 || !seen["classical"] || seen["middleearth"] || !seen["veyrnel"] || !seen["sengoku8"] || !seen["pure"] {
		t.Fatalf("registry = %v, want the 15 public-build ids", seen)
	}
}

func TestHundredLastYear(t *testing.T) {
	e, _ := Get("hundred")
	s, err := e.Variant.Start()
	if err != nil {
		t.Fatal(err)
	}
	// 31 decade cycles (moves in 1425 and 1430, builds in 1430, …, moves in 1725 and 1730, builds in 1730).
	if got := e.EffectiveLastYear(s.Phase().Year()); got != 1730 {
		t.Fatalf("hundred last year %d", got)
	}
}

func TestEffectiveLastYear(t *testing.T) {
	e, _ := Get("classical")
	if got := e.EffectiveLastYear(1901); got != 1931 {
		t.Fatalf("classical last year = %d, want 1931", got)
	}
	x := &Entry{LastYear: 1950}
	if got := x.EffectiveLastYear(1901); got != 1950 {
		t.Fatalf("explicit last year = %d", got)
	}
}

func TestSortedNations(t *testing.T) {
	e, _ := Get("classical")
	ns := e.SortedNations()
	for i := 1; i < len(ns); i++ {
		if ns[i-1] >= ns[i] {
			t.Fatalf("not sorted: %v", ns)
		}
	}
	if !e.HasNation("Russia") || e.HasNation("Narnia") {
		t.Fatal("HasNation wrong")
	}
}
