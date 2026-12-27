package main

import "testing"

func TestParseChatAddress(t *testing.T) {
	const room = "0123456789abcdef0123456789abcdef"

	accepted := []struct {
		name         string
		id           string
		base         string
		low, high    int
		paired, want bool
	}{
		{"bare", room, room, 0, 0, false, true},
		{"paired zero to one", room + "_0_1", room, 0, 1, true, true},
		{"paired single digits", room + "_9_42", room, 9, 42, true, true},
		{"paired upper boundary", room + "_62_63", room, 62, 63, true, true},
		{"paired from zero", room + "_0_63", room, 0, 63, true, true},
	}
	for _, tc := range accepted {
		t.Run(tc.name, func(t *testing.T) {
			base, low, high, paired, valid := parseChatAddress(tc.id)
			if base != tc.base || low != tc.low || high != tc.high || paired != tc.paired || valid != tc.want {
				t.Fatalf("parseChatAddress(%q) = (%q, %d, %d, %v, %v), want (%q, %d, %d, %v, %v)",
					tc.id, base, low, high, paired, valid, tc.base, tc.low, tc.high, tc.paired, tc.want)
			}
		})
	}

	rejected := []struct {
		name string
		id   string
	}{
		{"empty", ""},
		{"short bare hex", room[:31]},
		{"long bare hex", room + "0"},
		{"uppercase hex", "0123456789ABCDEF0123456789abcdef"},
		{"non-hex base", "0123456789abcdef0123456789abcdeg"},
		{"missing high field", room + "_0"},
		{"empty low field", room + "__1"},
		{"empty high field", room + "_0_"},
		{"excess field", room + "_0_1_2"},
		{"extra low underscore", room + "_0__1"},
		{"signed low", room + "_+0_1"},
		{"negative low", room + "_-0_1"},
		{"leading zero low", room + "_00_1"},
		{"leading zero high", room + "_0_01"},
		{"equal bounds", room + "_1_1"},
		{"descending bounds", room + "_2_1"},
		{"low exceeds max", room + "_64_65"},
		{"high exceeds max", room + "_0_64"},
		{"overflow bounds", room + "_999999999999999999999999_1"},
		{"decimal low", room + "_1.0_2"},
		{"hex low", room + "_0x1_2"},
		{"space low", room + "_ 1_2"},
		{"trailing newline", room + "_0_1\n"},
		{"unicode digit", room + "_١_2"},
		{"fullwidth digit", room + "_０_1"},
		{"path suffix", room + "_0_1/extra"},
		{"dot path", "../" + room + "_0_1"},
		{"escaped slash", room + "_0_1%2f"},
		{"query suffix", room + "_0_1?x=1"},
		{"backslash suffix", room + "_0_1\\x"},
		{"nul suffix", room + "_0_1\x00"},
		{"base underscore prefix", "_" + room + "_0_1"},
	}
	for _, tc := range rejected {
		t.Run(tc.name, func(t *testing.T) {
			base, low, high, paired, valid := parseChatAddress(tc.id)
			if base != "" || low != 0 || high != 0 || paired || valid {
				t.Fatalf("parseChatAddress(%q) = (%q, %d, %d, %v, %v), want zero, false, false",
					tc.id, base, low, high, paired, valid)
			}
		})
	}
}
