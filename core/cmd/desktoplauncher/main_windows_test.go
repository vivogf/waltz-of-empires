package main

import "testing"

func TestFailureMessage(t *testing.T) {
	for _, tt := range []struct {
		lang uintptr
		want string
	}{
		{0x0419, "ru"}, // Russian
		{0x0019, "ru"}, // Russian, neutral
		{0x0409, "en"}, // English
		{0x0804, "en"}, // Chinese
		{0x0000, "en"}, // Unknown
	} {
		if got := failureMessage(tt.lang, "en", "ru"); got != tt.want {
			t.Errorf("language %#x: got %q, want %q", tt.lang, got, tt.want)
		}
	}
}
