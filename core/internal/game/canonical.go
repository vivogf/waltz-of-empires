package game

import (
	"bytes"
	"encoding/json"
)

// Canonical renders v as compact JSON with every object's keys sorted. Slices keep their
// order, so callers sort them before. Same value => byte-identical output. Our own output
// always encodes, so an encoding failure is an internal error.
func Canonical(v any) (string, error) {
	raw, err := json.Marshal(v)
	if err != nil {
		return "", Errorf(CodeInternal, "encode: %v", err)
	}
	dec := json.NewDecoder(bytes.NewReader(raw))
	dec.UseNumber()
	var generic any
	if err := dec.Decode(&generic); err != nil {
		return "", Errorf(CodeInternal, "encode: %v", err)
	}
	var buf bytes.Buffer
	enc := json.NewEncoder(&buf)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(generic); err != nil {
		return "", Errorf(CodeInternal, "encode: %v", err)
	}
	return string(bytes.TrimRight(buf.Bytes(), "\n")), nil
}
