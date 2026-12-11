package core_test

import (
	"bytes"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// TestExportFixtures writes the JSON fixtures that the Kotlin fake engine replays. The
// source copies live in testdata/fixtures/ and are copied to the Android jvmTest resources.
// Without -update the test fails when either copy is missing, stale or differs from the
// current output, so fixtures cannot drift from the Go code.
//
// Two values are normalised so the files do not depend on test order or machine speed:
// every "gameId" becomes "g1" and every botThinkMs value becomes 0.

var fixtureDirs = []string{
	filepath.Join("testdata", "fixtures"),
	filepath.Join("..", "android", "shared", "src", "jvmTest", "resources", "fixtures"),
}

// normaliseFixture rewrites gameId values and botThinkMs times, then re-encodes canonically.
func normaliseFixture(t *testing.T, s string) string {
	t.Helper()
	dec := json.NewDecoder(strings.NewReader(s))
	dec.UseNumber()
	var v any
	if err := dec.Decode(&v); err != nil {
		t.Fatalf("fixture is not JSON: %v", err)
	}
	var walk func(v any)
	walk = func(v any) {
		switch x := v.(type) {
		case map[string]any:
			for k, child := range x {
				switch {
				case k == "gameId":
					x[k] = "g1"
				case k == "botThinkMs":
					for n := range child.(map[string]any) {
						child.(map[string]any)[n] = 0
					}
				default:
					walk(child)
				}
			}
		case []any:
			for _, child := range x {
				walk(child)
			}
		}
	}
	walk(v)
	var buf bytes.Buffer
	enc := json.NewEncoder(&buf)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(v); err != nil {
		t.Fatal(err)
	}
	return buf.String()
}

type fixtureError struct {
	Call  string   `json:"call"`
	Args  []string `json:"args"`
	Error string   `json:"error"`
}

// buildFixtures plays one scripted England game and a bot-only game and returns file name →
// raw output.
func buildFixtures(t *testing.T) map[string]string {
	t.Helper()
	out := map[string]string{}
	out["version"] = mustCall(t, "Version")
	out["variants"] = mustCall(t, "Variants")
	out["graph_classical"] = mustCall(t, "GraphJSON", "classical")

	newOut := mustCall(t, "NewGame", `{"variant":"classical","seed":1,"human":"England","botLevel":"random"}`)
	out["new_game_classical_england"] = newOut
	id := obj(t, newOut)["gameId"].(string)
	out["state_classical_england_s1901m"] = mustCall(t, "State", id)
	out["legal_orders_classical_england_s1901m"] = mustCall(t, "LegalOrders", id, "England")
	// The Kotlin autosave tests replay Save at every point of a Ready: after NewGame, after
	// Submit (the human's orders are pendingOrders), and after each Advance.
	out["save_classical_england_s1901m"] = mustCall(t, "Save", id)
	out["submit_classical_england_s1901m"] = mustCall(t, "Submit", id, "England",
		`{"orders":[["lon","Move","nth"],["edi","Move","nrg"],["lvp","Move","yor"],["par","Hold"]]}`)
	out["save_submitted_classical_england_s1901m"] = mustCall(t, "Save", id)
	out["advance_classical_england_s1901m"] = mustCall(t, "Advance", id)
	out["legal_orders_classical_england_f1901m"] = mustCall(t, "LegalOrders", id, "England")
	out["save_classical_england_f1901m"] = mustCall(t, "Save", id)
	out["submit_classical_england_f1901m"] = mustCall(t, "Submit", id, "England",
		`{"orders":[["nth","Move","nwy"],["yor","Hold"],["nrg","Hold"]]}`)
	out["save_submitted_classical_england_f1901m"] = mustCall(t, "Save", id)
	out["advance_classical_england_f1901m"] = mustCall(t, "Advance", id)
	st := callObj(t, "State", id)
	if y, s, typ := phaseOf(st["phase"]); y != 1901 || s != "Fall" || typ != "Adjustment" {
		t.Fatalf("scripted game stopped at %s, want Fall 1901 Adjustment", phaseStr(st["phase"]))
	}
	out["state_classical_england_f1901a"] = mustCall(t, "State", id)
	out["legal_orders_classical_england_f1901a"] = mustCall(t, "LegalOrders", id, "England")
	save := mustCall(t, "Save", id)
	out["save_classical_england_f1901a"] = save
	out["load_classical_england_f1901a"] = mustCall(t, "Load", save)

	out["save_classical_seed42_1905"] = playSave(t, `{"variant":"classical","seed":42,"human":"","botLevel":"random"}`)

	errs := []fixtureError{}
	for _, c := range [][]string{
		{"State", "no-such-game"},
		{"LegalOrders", id, "Narnia"},
		{"Submit", id, "England", `{"orders":`},
		{"NewGame", `{"variant":"nope","seed":1}`},
		{"Load", `{"version":2}`},
	} {
		_, err := calls[c[0]](c[1:]...)
		if err == nil {
			t.Fatalf("%v: no error", c)
		}
		args := append([]string(nil), c[1:]...)
		if args[0] == id {
			args[0] = "g1"
		}
		errs = append(errs, fixtureError{Call: c[0], Args: args, Error: strings.ReplaceAll(err.Error(), id, "g1")})
	}
	out["errors"] = toJSON(t, errs)
	return out
}

func TestExportFixtures(t *testing.T) {
	fixtures := buildFixtures(t)
	for name, raw := range fixtures {
		want := normaliseFixture(t, raw)
		for _, dir := range fixtureDirs {
			path := filepath.Join(dir, name+".json")
			if *update {
				if err := os.MkdirAll(dir, 0o755); err != nil {
					t.Fatal(err)
				}
				if err := os.WriteFile(path, []byte(want), 0o644); err != nil {
					t.Fatal(err)
				}
				continue
			}
			got, err := os.ReadFile(path)
			if err != nil {
				t.Fatalf("%v (run `go test ./... -run TestExportFixtures -update` in core/)", err)
			}
			if string(got) != want {
				t.Fatalf("%s differs from the current output (run `go test ./... -run TestExportFixtures -update` in core/)", path)
			}
		}
	}
	for _, dir := range fixtureDirs {
		entries, err := os.ReadDir(dir)
		if err != nil {
			t.Fatal(err)
		}
		for _, e := range entries {
			if _, ok := fixtures[strings.TrimSuffix(e.Name(), ".json")]; ok {
				continue
			}
			if !*update {
				t.Fatalf("stale fixture %s in %s", e.Name(), dir)
			}
			if err := os.Remove(filepath.Join(dir, e.Name())); err != nil {
				t.Fatal(err)
			}
		}
	}
}
