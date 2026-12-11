package game

import (
	"errors"
	"regexp"
	"strings"
	"testing"

	"github.com/zond/godip/state"
	"github.com/zond/godip/variants/classical"

	"greatpowers/core/variants"
)

var codedError = regexp.MustCompile(`^[a-z_]+: .+`)

func wantCoded(t *testing.T, err error, prefix string) {
	t.Helper()
	if err == nil {
		t.Fatalf("want error with prefix %q, got nil", prefix)
	}
	if !codedError.MatchString(err.Error()) || !strings.HasPrefix(err.Error(), prefix) {
		t.Fatalf("error %q, want prefix %q and shape '<code>: <detail>'", err, prefix)
	}
}

// brokenStart is classical with a Start that fails, as a broken generated variant would.
func brokenStart() *variants.Entry {
	v := classical.ClassicalVariant
	v.Start = func() (*state.State, error) { return nil, errors.New("no start units") }
	return &variants.Entry{ID: "broken", Variant: v}
}

func TestStartErrorsAreCoded(t *testing.T) {
	e := brokenStart()
	_, err := New("g1", e, Config{Variant: "broken", Seed: 1})
	wantCoded(t, err, "internal: variant broken start: no start units")
	_, err = BuildGraph(e)
	wantCoded(t, err, "internal: variant broken start: no start units")
	f := newClassical(t, "England").Save()
	f.Variant = "broken"
	_, err = FromSave("g1", e, f)
	wantCoded(t, err, "internal: variant broken start: no start units")
}

func TestCanonicalErrorIsCoded(t *testing.T) {
	_, err := Canonical(map[string]any{"c": make(chan int)})
	wantCoded(t, err, "internal: encode: ")
}

// A pending order that godip cannot parse (only reachable by bypassing Submit and FromSave)
// gives a coded error and leaves the game untouched.
func TestAdvanceUnparsablePendingIsCoded(t *testing.T) {
	g := newClassical(t, "England")
	before := g.Save()
	g.Pending["England"] = [][]string{{"lon", "Fly", "x"}}
	_, err := g.Advance()
	wantCoded(t, err, "internal: pending order [lon Fly x] of England does not parse")
	if after := g.Save(); after.Phase != before.Phase || len(after.History) != 0 {
		t.Fatalf("game changed: %v", after.Phase)
	}
}

func newClassical(t *testing.T, human string) *Game {
	t.Helper()
	e, ok := variants.Get("classical")
	if !ok {
		t.Fatal("classical not registered")
	}
	g, err := New("g1", e, Config{Variant: "classical", Seed: 1, Human: human, BotLevel: LevelRandom})
	if err != nil {
		t.Fatal(err)
	}
	return g
}
