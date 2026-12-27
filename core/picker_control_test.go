package core_test

import (
	"reflect"
	"testing"
)

func TestPickerControl(t *testing.T) {
	for _, raw := range obj(t, mustCall(t, "Variants"))["variants"].([]any) {
		v := raw.(map[string]any)
		if !v["inPicker"].(bool) {
			continue
		}
		id := v["id"].(string)
		state := obj(t, mustCall(t, "NewGame", `{"variant":"`+id+`","seed":13,"human":""}`))["state"].(map[string]any)
		if !reflect.DeepEqual(v["startControl"], state["control"]) {
			t.Fatalf("preview differs from game for %s", id)
		}
	}
}
