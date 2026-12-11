package core

import (
	"strings"
	"testing"

	"greatpowers/core/internal/game"
)

// A game without a godip state makes State dereference nil inside the call path.
func TestPanicBecomesInternalError(t *testing.T) {
	mu.Lock()
	games["broken"] = &game.Game{ID: "broken"}
	mu.Unlock()
	defer func() {
		mu.Lock()
		delete(games, "broken")
		mu.Unlock()
	}()

	out, err := State("broken")
	if err == nil {
		t.Fatalf("want error, got %s", out)
	}
	if !strings.HasPrefix(err.Error(), "internal: ") {
		t.Fatalf("error %q does not start with internal:", err)
	}
	if out != "" {
		t.Fatalf("output %q alongside internal error", out)
	}
	if _, err := Version(); err != nil {
		t.Fatalf("Version after panic: %v", err)
	}
	if _, err := State("broken"); err == nil || !strings.HasPrefix(err.Error(), "internal: ") {
		t.Fatalf("store mutex not released after panic: %v", err)
	}
}
