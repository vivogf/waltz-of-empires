package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"reflect"
	"sort"
	"strings"
	"testing"
)

// normalise replaces gameId values and botThinkMs times, as the committed report files do.
func normalise(v any) any {
	switch x := v.(type) {
	case map[string]any:
		for k, child := range x {
			switch k {
			case "gameId":
				x[k] = "g1"
			case "botThinkMs":
				for n := range child.(map[string]any) {
					child.(map[string]any)[n] = float64(0)
				}
			default:
				normalise(child)
			}
		}
	case []any:
		for _, child := range x {
			normalise(child)
		}
	}
	return v
}

// TestScenarioReports (VAL-ANIM-001, corecli surface): for every expected-outcome file in
// testdata/scenario-reports, a copy of the scenario save gets the file's `submit` orders with
// `corecli submit`, then `corecli advance` prints the file's `advance` output.
func TestScenarioReports(t *testing.T) {
	reports, err := filepath.Glob(filepath.Join("..", "..", "testdata", "scenario-reports", "*.json"))
	if err != nil || len(reports) < 11 {
		t.Fatalf("%d report files, err %v", len(reports), err)
	}
	for _, rp := range reports {
		name := filepath.Base(rp)
		t.Run(strings.TrimSuffix(name, ".json"), func(t *testing.T) {
			raw, err := os.ReadFile(rp)
			if err != nil {
				t.Fatal(err)
			}
			var want struct {
				Submit  map[string][][]string `json:"submit"`
				Advance any                   `json:"advance"`
			}
			if err := json.Unmarshal(raw, &want); err != nil {
				t.Fatal(err)
			}
			save, err := os.ReadFile(filepath.Join("..", "..", "testdata", "scenarios", name))
			if err != nil {
				t.Fatal(err)
			}
			path := filepath.Join(t.TempDir(), name)
			if err := os.WriteFile(path, save, 0o644); err != nil {
				t.Fatal(err)
			}
			nations := make([]string, 0, len(want.Submit))
			for n := range want.Submit {
				nations = append(nations, n)
			}
			sort.Strings(nations)
			for _, n := range nations {
				orders, _ := json.Marshal(map[string]any{"orders": want.Submit[n]})
				out, err := run([]string{"submit", path, n, string(orders)})
				if err != nil || !strings.Contains(out, `"accepted":`+itoa(len(want.Submit[n]))) {
					t.Fatalf("submit %s: err %v, %s", n, err, out)
				}
			}
			out, err := run([]string{"advance", path})
			if err != nil {
				t.Fatal(err)
			}
			var got any
			if err := json.Unmarshal([]byte(out), &got); err != nil {
				t.Fatal(err)
			}
			if !reflect.DeepEqual(normalise(got), normalise(want.Advance)) {
				t.Fatalf("corecli advance differs from %s:\n%.600s", name, out)
			}
		})
	}
}

func itoa(n int) string {
	b, _ := json.Marshal(n)
	return string(b)
}
