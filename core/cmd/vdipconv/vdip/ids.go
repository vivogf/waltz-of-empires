package vdip

import (
	"fmt"
	"strings"
	"unicode"
)

// Province ids are generated deterministically from the territory names, in source row order:
//
//  1. The name is decoded (DisplayName), accents are removed, apostrophes dropped, and it is
//     split into lower-case words of letters. Filler words (of, the, and, de, …) are dropped
//     unless nothing else is left.
//  2. Candidates, first unused wins: one word → its first 3 letters; two words → first letter of
//     the first word + first 2 letters of the second; three or more → the initials of the
//     first three words; then the first 3 letters of all letters joined; then the first letter
//     plus any 2 later letters (in order); then the same with 4 letters; then the first letter
//     plus any 2 letters a–z.
//  3. A coast row "X (North Coast)" gets <id of X>/nc (South sc, East ec, West wc); coast words
//     that are not compass points need an explicit entry in the map spec (CoastSuffix).

var fillerWords = map[string]bool{
	"of": true, "the": true, "and": true, "de": true, "del": true, "la": true, "le": true,
	"du": true, "des": true, "da": true, "do": true, "di": true, "el": true,
}

var compassCoasts = map[string]string{"North": "nc", "South": "sc", "East": "ec", "West": "wc"}

// accentFold maps accented Latin letters to their base letter.
var accentFold = map[rune]rune{}

func init() {
	for base, accented := range map[rune]string{
		'a': "àáâãäåÀÁÂÃÄÅ", 'c': "çÇ", 'e': "èéêëÈÉÊË", 'i': "ìíîïÌÍÎÏ", 'n': "ñÑ",
		'o': "òóôõöøÒÓÔÕÖØ", 'u': "ùúûüÙÚÛÜ", 'y': "ýÿÝ",
	} {
		for _, r := range accented {
			accentFold[r] = base
		}
	}
}

// nameWords returns the lower-case ASCII words of a territory name.
func nameWords(name string) []string {
	var b strings.Builder
	for _, r := range DisplayName(name) {
		if f, ok := accentFold[r]; ok {
			r = f
		}
		switch {
		case r == '\'', r == '’':
			// drop apostrophes
		case r < 128 && unicode.IsLetter(r):
			b.WriteRune(unicode.ToLower(r))
		default:
			b.WriteByte(' ')
		}
	}
	all := strings.Fields(b.String())
	var words []string
	for _, w := range all {
		if !fillerWords[w] {
			words = append(words, w)
		}
	}
	if len(words) == 0 {
		return all
	}
	return words
}

// idCandidates lists the id candidates of a name in preference order (see the file comment).
func idCandidates(name string) []string {
	words := nameWords(name)
	letters := strings.Join(words, "")
	var out []string
	add := func(s string) {
		if len(s) >= 3 && len(s) <= 4 {
			out = append(out, s)
		}
	}
	if len(letters) == 0 {
		return nil
	}
	switch {
	case len(words) == 1:
		add(prefix(words[0], 3))
	case len(words) == 2:
		add(words[0][:1] + prefix(words[1], 2))
	default:
		add(words[0][:1] + words[1][:1] + words[2][:1])
	}
	add(prefix(letters, 3))
	for i := 1; i < len(letters); i++ {
		for j := i + 1; j < len(letters); j++ {
			add(letters[:1] + letters[i:i+1] + letters[j:j+1])
		}
	}
	add(prefix(letters, 4))
	for i := 1; i < len(letters); i++ {
		for j := i + 1; j < len(letters); j++ {
			for k := j + 1; k < len(letters); k++ {
				add(letters[:1] + letters[i:i+1] + letters[j:j+1] + letters[k:k+1])
			}
		}
	}
	for a := 'a'; a <= 'z'; a++ {
		for b := 'a'; b <= 'z'; b++ {
			add(letters[:1] + string(a) + string(b))
		}
	}
	return out
}

func prefix(s string, n int) string {
	if len(s) < n {
		return s
	}
	return s[:n]
}

// IDEntry is one row of a generated mapping table.
type IDEntry struct {
	Name string // exact vDiplomacy territory name
	ID   string // province id, "<base>/<nc|sc|ec|wc>" for coast rows
}

// AssignIDs gives every non-deleted territory an id, in source row order. coastSuffix maps a
// full coast-row name to its suffix when the coast word is not a compass point.
func AssignIDs(m *Map, coastSuffix map[string]string) ([]IDEntry, error) {
	used := map[string]bool{}
	byName := map[string]string{}
	var res []IDEntry
	for _, t := range m.Territories {
		if t.Deleted {
			continue
		}
		var id string
		if t.Parent != "" {
			suf, ok := coastSuffix[t.Name]
			if !ok {
				suf, ok = compassCoasts[t.Coast]
			}
			if !ok {
				return nil, fmt.Errorf("%s: coast %q needs a CoastSuffix entry", m.Folder, t.Name)
			}
			id = byName[t.Parent] + "/" + suf
		} else {
			for _, c := range idCandidates(t.Name) {
				if !used[c] {
					id = c
					break
				}
			}
			if id == "" {
				return nil, fmt.Errorf("%s: no free id for %q", m.Folder, t.Name)
			}
		}
		if used[id] {
			return nil, fmt.Errorf("%s: duplicate id %q (%q)", m.Folder, id, t.Name)
		}
		used[id] = true
		byName[t.Name] = id
		res = append(res, IDEntry{Name: t.Name, ID: id})
	}
	return res, nil
}
