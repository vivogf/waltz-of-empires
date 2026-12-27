package main

import "strings"

func parseChatAddress(id string) (base string, low, high int, paired, valid bool) {
	if chatRoomID.MatchString(id) {
		return id, 0, 0, false, true
	}

	base, rangePart, ok := strings.Cut(id, "_")
	if !ok || !chatRoomID.MatchString(base) {
		return "", 0, 0, false, false
	}
	lowPart, highPart, ok := strings.Cut(rangePart, "_")
	if !ok {
		return "", 0, 0, false, false
	}
	low, ok = parseChatAddressIndex(lowPart)
	if !ok {
		return "", 0, 0, false, false
	}
	high, ok = parseChatAddressIndex(highPart)
	if !ok || low >= high {
		return "", 0, 0, false, false
	}
	return base, low, high, true, true
}

func parseChatAddressIndex(s string) (int, bool) {
	if len(s) == 0 || len(s) > 2 || (len(s) > 1 && s[0] == '0') {
		return 0, false
	}
	index := 0
	for i := 0; i < len(s); i++ {
		if s[i] < '0' || s[i] > '9' {
			return 0, false
		}
		index = index*10 + int(s[i]-'0')
	}
	if index > 63 {
		return 0, false
	}
	return index, true
}
