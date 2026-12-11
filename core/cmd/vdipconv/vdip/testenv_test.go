package vdip

import (
	"flag"
	"path/filepath"
	"testing"
)

// The fixture command `go test ./... -run TestExportFixtures -update` passes -update to every
// test binary; without this declaration this package would fail with "flag provided but not
// defined". The flag has no effect here.
var _ = flag.Bool("update", false, "used only by package core tests")

// testCache opens the committed vDiplomacy cache (cmd/vdipconv/testdata/vdiplomacy).
func testCache(t *testing.T) *Cache {
	t.Helper()
	c, err := OpenCache(filepath.Join("..", "testdata", "vdiplomacy"))
	if err != nil {
		t.Fatal(err)
	}
	if len(c.Paths()) == 0 {
		t.Fatal("empty vDiplomacy cache")
	}
	return c
}

func mustLoad(t *testing.T, id string) *Converted {
	t.Helper()
	spec, ok := SpecByID(id)
	if !ok {
		t.Fatalf("no spec %q", id)
	}
	c, err := Load(spec, testCache(t).Read)
	if err != nil {
		t.Fatal(err)
	}
	return c
}
