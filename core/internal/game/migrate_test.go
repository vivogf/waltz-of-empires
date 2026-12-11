package game

import (
	"encoding/json"
	"errors"
	"reflect"
	"testing"
)

func TestParseSaveVersion(t *testing.T) {
	cases := []struct {
		raw    string
		want   int
		prefix string
	}{
		{"1", 1, ""},
		{" 1 ", 1, ""},
		{"2", 0, "save: unsupported version 2"},
		{"999", 0, "save: unsupported version 999"},
		{"0", 0, "save: unsupported version 0"},
		{"-3", 0, "save: unsupported version -3"},
		{"99999999999999999999", 0, "save: unsupported version 99999999999999999999"},
		{"-99999999999999999999", 0, "save: unsupported version -99999999999999999999"},
		{`"1"`, 0, `save: bad version "1"`},
		{"1.5", 0, "save: bad version 1.5"},
		{"1e3", 0, "save: bad version 1e3"},
		{"true", 0, "save: bad version true"},
	}
	for _, c := range cases {
		got, err := ParseSaveVersion(c.raw, SaveFormat)
		if c.prefix == "" {
			if err != nil || got != c.want {
				t.Fatalf("%q: %d, %v; want %d", c.raw, got, err, c.want)
			}
			continue
		}
		if err == nil || err.Error() != c.prefix {
			t.Fatalf("%q: %v, want %q", c.raw, err, c.prefix)
		}
	}
	// A version below the current one is accepted for migration.
	if v, err := ParseSaveVersion("2", 3); err != nil || v != 2 {
		t.Fatalf("v2 of current 3: %d, %v", v, err)
	}
}

// The chain test runs the framework with a fake format history (1 → 2 → 3), because the
// shipped format is still 1 and has no migration steps yet.
func TestMigrateChain(t *testing.T) {
	steps := map[int]Migration{
		1: func(m map[string]json.RawMessage) error { // v2 renamed "dislodgeds" to "retreating"
			m["retreating"] = m["dislodgeds"]
			delete(m, "dislodgeds")
			return nil
		},
		2: func(m map[string]json.RawMessage) error { // v3 added "notes"
			m["notes"] = json.RawMessage(`[]`)
			return nil
		},
	}
	in := []byte(`{"version":1,"variant":"classical","dislodgeds":{"ser":{"nation":"Austria","type":"Army"}}}`)
	out, err := migrate(in, 1, 3, steps)
	if err != nil {
		t.Fatal(err)
	}
	var got, want any
	json.Unmarshal(out, &got)
	json.Unmarshal([]byte(`{"version":3,"variant":"classical","retreating":{"ser":{"nation":"Austria","type":"Army"}},"notes":[]}`), &want)
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("migrated %s", out)
	}
	if out, err := migrate(in, 2, 3, steps); err != nil || !json.Valid(out) {
		t.Fatalf("from 2: %v", err)
	}

	// The current version passes through byte for byte.
	if out, err := migrate(in, 3, 3, steps); err != nil || string(out) != string(in) {
		t.Fatalf("current version changed: %s %v", out, err)
	}
	if out, err := MigrateSave(in, SaveFormat); err != nil || string(out) != string(in) {
		t.Fatalf("v1 changed: %s %v", out, err)
	}

	// A version with no step is unsupported; a failing step is a coded save error.
	if _, err := migrate(in, 1, 3, map[int]Migration{2: steps[2]}); err == nil || err.Error() != "save: unsupported version 1" {
		t.Fatalf("missing step: %v", err)
	}
	bad := map[int]Migration{1: func(map[string]json.RawMessage) error { return errors.New("no units") }, 2: steps[2]}
	if _, err := migrate(in, 1, 3, bad); err == nil || err.Error() != "save: migrate version 1 to 2: no units" {
		t.Fatalf("failing step: %v", err)
	}
	for _, v := range []int{0, 4} {
		if _, err := migrate(in, v, 3, steps); err == nil || err.Error() != "save: unsupported version "+string(rune('0'+v)) {
			t.Fatalf("version %d: %v", v, err)
		}
	}
}

// Every shipped format below the current one has a migration step.
func TestMigrationsCoverEveryOldVersion(t *testing.T) {
	for v := 1; v < SaveFormat; v++ {
		if migrations[v] == nil {
			t.Fatalf("no migration from version %d", v)
		}
	}
	for v := range migrations {
		if v < 1 || v >= SaveFormat {
			t.Fatalf("migration from version %d outside 1..%d", v, SaveFormat-1)
		}
	}
}
