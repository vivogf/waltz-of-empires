package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestRun(t *testing.T) {
	for _, c := range []struct {
		args    []string
		prefix  string
		wantErr bool
	}{
		{[]string{"version"}, `{"core":`, false},
		{[]string{"variants"}, `{"variants":[`, false},
		{[]string{"new", `{"variant":"pure","seed":1}`}, `{"gameId":"g`, false},
		{[]string{"graph", "classical"}, `{"edges":[`, false},
		{[]string{"graph", "nope"}, "", true},
		{[]string{"graph"}, "", true},
		{[]string{"bogus"}, "", true},
		{[]string{"play", "--bogus"}, "", true},
		{nil, "", true},
	} {
		out, err := run(c.args)
		if (err != nil) != c.wantErr || !strings.HasPrefix(out, c.prefix) {
			t.Fatalf("%v: out=%.40q err=%v", c.args, out, err)
		}
	}
}

func TestSaveFileCommands(t *testing.T) {
	path := filepath.Join(t.TempDir(), "g.json")
	steps := []struct {
		args []string
		want string
	}{
		{[]string{"save", `{"variant":"classical","seed":3,"human":"England","botLevel":"random"}`, path}, `"version":1`},
		{[]string{"legal", path, "England"}, `"tree":{"edi":`},
		{[]string{"submit", path, "England", `{"orders":[["lon","Move","nth"]]}`}, `"accepted":1`},
		{[]string{"state", path}, `"pendingOrders":{"England":[["lon","Move","nth"]]}`},
		{[]string{"advance", path}, `"phase":{"season":"Fall","type":"Movement","year":1901}`},
		{[]string{"state", path}, `{"nation":"England","province":"nth","type":"Fleet"}`},
	}
	for _, s := range steps {
		out, err := run(s.args)
		if err != nil || !strings.Contains(out, s.want) {
			t.Fatalf("%v: err=%v, output lacks %s:\n%.300s", s.args[0], err, s.want, out)
		}
	}
	if _, err := os.Stat(path); err != nil {
		t.Fatal(err)
	}
}

// --levels is the same as --level (architecture §3.5 spells it --levels).
func TestPlayLevels(t *testing.T) {
	for _, level := range []string{"random", "easy", "normal", "hard"} {
		a, err := run([]string{"play", "--variant", "pure", "--seed", "1", "--until", "1906", "--levels", level})
		if err != nil {
			t.Fatalf("%s: %v", level, err)
		}
		b, err := run([]string{"play", "--variant", "pure", "--seed", "1", "--until", "1906", "--level", level})
		if err != nil || a != b {
			t.Fatalf("%s: --levels and --level differ (err %v)", level, err)
		}
	}
	if _, err := run([]string{"play", "--levels", "nope"}); err == nil || !strings.HasPrefix(err.Error(), "bad_config: ") {
		t.Fatalf("unknown level: %v", err)
	}
	if _, err := run([]string{"play", "--level", "easy", "--levels", "hard"}); err == nil {
		t.Fatal("conflicting --level/--levels accepted")
	}
}

func TestPlayDeterministic(t *testing.T) {
	a, err := run([]string{"play", "--variant", "classical", "--seed", "7", "--until", "1905"})
	if err != nil {
		t.Fatal(err)
	}
	b, _ := run([]string{"play", "--variant", "classical", "--seed", "7", "--until", "1905"})
	c, _ := run([]string{"play", "--variant", "classical", "--seed", "8", "--until", "1905"})
	if a != b {
		t.Fatal("same seed, different output")
	}
	if a == c {
		t.Fatal("different seeds, same output")
	}
	lines := strings.Split(a, "\n")
	if !strings.HasPrefix(lines[len(lines)-1], "winner: ") || !strings.HasPrefix(lines[len(lines)-2], "final SCs: ") {
		t.Fatalf("tail %q", lines[len(lines)-2:])
	}
	if !strings.Contains(a, "1905 Fall Adjustment: ") && !strings.Contains(a, "winner: ") {
		t.Fatal("did not reach Fall 1905 Adjustment")
	}
}

// VAL-VAR-014 / VAL-VAR-020: `play --levels normal` plays a new map to the end; civilwar opens
// with its build phase, hundred steps 5 years per turn, and every Advance call reports its SC total.
func TestPlayNewMaps(t *testing.T) {
	cw, err := run([]string{"play", "--variant", "civilwar", "--seed", "1", "--levels", "normal"})
	if err != nil {
		t.Fatal(err)
	}
	lines := strings.Split(cw, "\n")
	if !strings.HasPrefix(lines[1], "1860 Spring Adjustment: ") || !strings.Contains(lines[1], "built=6") {
		t.Fatalf("civilwar first phase %q", lines[1])
	}
	if last := lines[len(lines)-1]; !strings.HasPrefix(last, "winner: ") || strings.Contains(last, "stopped") {
		t.Fatalf("civilwar did not finish: %q", last)
	}
	if !strings.Contains(lines[1], " scTotal=6") {
		t.Fatalf("no SC total on %q", lines[1])
	}
	h, err := run([]string{"play", "--variant", "hundred", "--seed", "1", "--levels", "normal", "--until", "1440"})
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(h, "\n1425 Year Movement: ") || !strings.Contains(h, "\n1430 Year Movement: ") || strings.Contains(h, "\n1426 ") {
		t.Fatalf("hundred years:\n%s", h)
	}
	a, _ := run([]string{"play", "--variant", "pure", "--seed", "1", "--level", "normal"})
	b, _ := run([]string{"play", "--variant", "pure", "--seed", "1", "--levels", "normal"})
	if a != b || a == "" {
		t.Fatal("--levels is not the same as --level")
	}
}
