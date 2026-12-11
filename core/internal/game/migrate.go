package game

import (
	"encoding/json"
	"errors"
	"strconv"
	"strings"
)

// Migration upgrades a decoded save object by one format version, in place. Load sets the
// "version" key itself after each step.
type Migration func(save map[string]json.RawMessage) error

// migrations[v] turns a version-v save into a version-(v+1) save. When SaveFormat is
// raised to N, add migrations[N-1] and keep every older step, so a save of any shipped
// version still loads. Format 1 is the first format, so there are no steps yet.
var migrations = map[int]Migration{}

// ParseSaveVersion reads the raw JSON "version" value of a save. Only integers from 1 to
// current are accepted; an integer outside that range (also one too large for int) is an
// unsupported version.
func ParseSaveVersion(raw string, current int) (int, error) {
	raw = strings.TrimSpace(raw)
	v, err := strconv.Atoi(raw)
	if errors.Is(err, strconv.ErrRange) {
		return 0, Errorf(CodeSave, "unsupported version %s", raw)
	}
	if err != nil {
		return 0, Errorf(CodeSave, "bad version %s", raw)
	}
	if v < 1 || v > current {
		return 0, Errorf(CodeSave, "unsupported version %d", v)
	}
	return v, nil
}

// MigrateSave returns the save JSON of format version in the current format SaveFormat.
// A save that is already current is returned unchanged.
func MigrateSave(raw []byte, version int) ([]byte, error) {
	return migrate(raw, version, SaveFormat, migrations)
}

func migrate(raw []byte, from, to int, steps map[int]Migration) ([]byte, error) {
	if from < 1 || from > to {
		return nil, Errorf(CodeSave, "unsupported version %d", from)
	}
	if from == to {
		return raw, nil
	}
	for v := from; v < to; v++ {
		if steps[v] == nil {
			return nil, Errorf(CodeSave, "unsupported version %d", from)
		}
	}
	var m map[string]json.RawMessage
	if err := json.Unmarshal(raw, &m); err != nil {
		return nil, Errorf(CodeBadJSON, "%v", err)
	}
	for v := from; v < to; v++ {
		if err := steps[v](m); err != nil {
			return nil, Errorf(CodeSave, "migrate version %d to %d: %v", v, v+1, err)
		}
		m["version"] = json.RawMessage(strconv.Itoa(v + 1))
	}
	out, err := json.Marshal(m)
	if err != nil {
		return nil, Errorf(CodeInternal, "encode migrated save: %v", err)
	}
	return out, nil
}
