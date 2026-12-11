package vdip

import (
	"fmt"
	"strconv"
	"strings"
)

// This file is a tiny reader for the PHP subset used by vDiplomacy map files: array literals
// of strings and numbers assigned to variables or properties. It never executes anything.

type tokKind int

const (
	tEOF tokKind = iota
	tIdent
	tVar
	tString
	tNumber
	tPunct
)

type token struct {
	kind tokKind
	text string
	pos  int
}

func (t token) is(kind tokKind, text string) bool { return t.kind == kind && t.text == text }

// lexPHP splits PHP source into tokens, dropping comments and whitespace.
func lexPHP(src string) ([]token, error) {
	var toks []token
	i := 0
	for i < len(src) {
		c := src[i]
		switch {
		case c == ' ' || c == '\t' || c == '\n' || c == '\r':
			i++
		case c == '#' || (c == '/' && i+1 < len(src) && src[i+1] == '/'):
			for i < len(src) && src[i] != '\n' {
				i++
			}
		case c == '/' && i+1 < len(src) && src[i+1] == '*':
			end := strings.Index(src[i+2:], "*/")
			if end < 0 {
				return nil, fmt.Errorf("php: unterminated comment at %d", i)
			}
			i += end + 4
		case c == '\'':
			s, n, err := lexSingle(src, i)
			if err != nil {
				return nil, err
			}
			toks = append(toks, token{tString, s, i})
			i = n
		case c == '"':
			s, n, err := lexDouble(src, i)
			if err != nil {
				return nil, err
			}
			toks = append(toks, token{tString, s, i})
			i = n
		case c == '$':
			j := i + 1
			for j < len(src) && isIdentByte(src[j]) {
				j++
			}
			toks = append(toks, token{tVar, src[i+1 : j], i})
			i = j
		case c >= '0' && c <= '9':
			j := i
			for j < len(src) && (src[j] >= '0' && src[j] <= '9' || src[j] == '.') {
				j++
			}
			toks = append(toks, token{tNumber, src[i:j], i})
			i = j
		case isIdentByte(c):
			j := i
			for j < len(src) && isIdentByte(src[j]) {
				j++
			}
			toks = append(toks, token{tIdent, src[i:j], i})
			i = j
		default:
			p := string(c)
			for _, two := range []string{"=>", "->", "::", "=="} {
				if strings.HasPrefix(src[i:], two) {
					p = two
					break
				}
			}
			toks = append(toks, token{tPunct, p, i})
			i += len(p)
		}
	}
	toks = append(toks, token{tEOF, "", len(src)})
	return toks, nil
}

func isIdentByte(c byte) bool {
	return c == '_' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c >= 0x80
}

// lexSingle reads a single-quoted PHP string: only \\ and \' are escapes.
func lexSingle(src string, i int) (string, int, error) {
	var b strings.Builder
	j := i + 1
	for j < len(src) {
		c := src[j]
		if c == '\\' && j+1 < len(src) && (src[j+1] == '\\' || src[j+1] == '\'') {
			b.WriteByte(src[j+1])
			j += 2
			continue
		}
		if c == '\'' {
			return b.String(), j + 1, nil
		}
		b.WriteByte(c)
		j++
	}
	return "", 0, fmt.Errorf("php: unterminated string at %d", i)
}

// lexDouble reads a double-quoted PHP string with the common escapes; variables are kept as text.
func lexDouble(src string, i int) (string, int, error) {
	var b strings.Builder
	j := i + 1
	for j < len(src) {
		c := src[j]
		if c == '\\' && j+1 < len(src) {
			switch src[j+1] {
			case 'n':
				b.WriteByte('\n')
			case 't':
				b.WriteByte('\t')
			case '\\', '"', '$':
				b.WriteByte(src[j+1])
			default:
				b.WriteByte('\\')
				b.WriteByte(src[j+1])
			}
			j += 2
			continue
		}
		if c == '"' {
			return b.String(), j + 1, nil
		}
		b.WriteByte(c)
		j++
	}
	return "", 0, fmt.Errorf("php: unterminated string at %d", i)
}

// phpValue is a parsed literal: a string, a number or an array of items.
type phpValue struct {
	isArray bool
	isNum   bool
	str     string
	num     int
	items   []phpItem
}

type phpItem struct {
	key *phpValue
	val phpValue
}

type phpParser struct {
	toks []token
	pos  int
}

func (p *phpParser) peek() token { return p.toks[p.pos] }
func (p *phpParser) next() token {
	t := p.toks[p.pos]
	if t.kind != tEOF {
		p.pos++
	}
	return t
}

func (p *phpParser) expect(kind tokKind, text string) error {
	t := p.next()
	if !t.is(kind, text) {
		return fmt.Errorf("php: want %q at %d, got %q", text, t.pos, t.text)
	}
	return nil
}

func (p *phpParser) value() (phpValue, error) {
	t := p.next()
	switch {
	case t.kind == tString:
		return phpValue{str: t.text}, nil
	case t.kind == tNumber:
		n, err := strconv.Atoi(t.text)
		if err != nil {
			return phpValue{}, fmt.Errorf("php: number %q at %d: %v", t.text, t.pos, err)
		}
		return phpValue{isNum: true, num: n, str: t.text}, nil
	case t.is(tPunct, "-") && p.peek().kind == tNumber:
		v, err := p.value()
		v.num = -v.num
		v.str = "-" + v.str
		return v, err
	case t.kind == tIdent && strings.EqualFold(t.text, "array"):
		if err := p.expect(tPunct, "("); err != nil {
			return phpValue{}, err
		}
		return p.items(")")
	case t.is(tPunct, "["):
		return p.items("]")
	}
	return phpValue{}, fmt.Errorf("php: unexpected %q at %d", t.text, t.pos)
}

func (p *phpParser) items(closer string) (phpValue, error) {
	arr := phpValue{isArray: true}
	for {
		if p.peek().is(tPunct, closer) {
			p.next()
			return arr, nil
		}
		v, err := p.value()
		if err != nil {
			return phpValue{}, err
		}
		item := phpItem{val: v}
		if p.peek().is(tPunct, "=>") {
			p.next()
			k := v
			item.key = &k
			if item.val, err = p.value(); err != nil {
				return phpValue{}, err
			}
		}
		arr.items = append(arr.items, item)
		switch t := p.next(); {
		case t.is(tPunct, ","):
		case t.is(tPunct, closer):
			return arr, nil
		default:
			return phpValue{}, fmt.Errorf("php: want , or %s at %d, got %q", closer, t.pos, t.text)
		}
	}
}

// phpFile is a lexed PHP file with lookups for the assignments vDiplomacy map files use.
type phpFile struct {
	src  string
	toks []token
}

func parsePHP(src string) (*phpFile, error) {
	toks, err := lexPHP(src)
	if err != nil {
		return nil, err
	}
	return &phpFile{src: src, toks: toks}, nil
}

// assigned returns the literal assigned to `$name = <literal>` (also `public $name = …`).
// ok is false when there is no such assignment of a literal.
func (f *phpFile) assigned(name string) (phpValue, bool, error) {
	for i := 0; i+2 < len(f.toks); i++ {
		if f.toks[i].kind != tVar || f.toks[i].text != name || !f.toks[i+1].is(tPunct, "=") {
			continue
		}
		t := f.toks[i+2]
		if t.kind == tVar {
			continue // `$countries=$this->countries;`
		}
		p := &phpParser{toks: f.toks, pos: i + 2}
		v, err := p.value()
		if err != nil {
			return phpValue{}, false, fmt.Errorf("$%s: %v", name, err)
		}
		return v, true, nil
	}
	return phpValue{}, false, nil
}

// thisAssigned returns the literal of `$this->prop = <literal>`.
func (f *phpFile) thisAssigned(prop string) (phpValue, bool, error) {
	for i := 0; i+4 < len(f.toks); i++ {
		if f.toks[i].kind == tVar && f.toks[i].text == "this" && f.toks[i+1].is(tPunct, "->") &&
			f.toks[i+2].is(tIdent, prop) && f.toks[i+3].is(tPunct, "=") {
			p := &phpParser{toks: f.toks, pos: i + 4}
			v, err := p.value()
			if err != nil {
				return phpValue{}, false, fmt.Errorf("$this->%s: %v", prop, err)
			}
			return v, true, nil
		}
	}
	return phpValue{}, false, nil
}

// thisIndexed returns every `$this->prop['key'] = 'value'` assignment in source order.
func (f *phpFile) thisIndexed(prop string) [][2]string {
	var res [][2]string
	for i := 0; i+7 < len(f.toks); i++ {
		t := f.toks
		if t[i].kind == tVar && t[i].text == "this" && t[i+1].is(tPunct, "->") && t[i+2].is(tIdent, prop) &&
			t[i+3].is(tPunct, "[") && t[i+4].kind == tString && t[i+5].is(tPunct, "]") &&
			t[i+6].is(tPunct, "=") && t[i+7].kind == tString {
			res = append(res, [2]string{t[i+4].text, t[i+7].text})
		}
	}
	return res
}

// listVars returns the variable names of `list($a, $b, …) = $rowVar`.
func (f *phpFile) listVars(rowVar string) ([]string, bool) {
	for i := 0; i+1 < len(f.toks); i++ {
		if !f.toks[i].is(tIdent, "list") || !f.toks[i+1].is(tPunct, "(") {
			continue
		}
		var vars []string
		j := i + 2
		for ; j < len(f.toks) && !f.toks[j].is(tPunct, ")"); j++ {
			if f.toks[j].kind == tVar {
				vars = append(vars, f.toks[j].text)
			}
		}
		if j+2 < len(f.toks) && f.toks[j+1].is(tPunct, "=") && f.toks[j+2].kind == tVar && f.toks[j+2].text == rowVar {
			return vars, true
		}
	}
	return nil, false
}

// hasEmptyMethod reports whether the file defines `function name() { }` with an empty body.
func (f *phpFile) hasEmptyMethod(name string) bool {
	for i := 0; i+5 < len(f.toks); i++ {
		t := f.toks
		if t[i].is(tIdent, "function") && t[i+1].is(tIdent, name) && t[i+2].is(tPunct, "(") &&
			t[i+3].is(tPunct, ")") && t[i+4].is(tPunct, "{") && t[i+5].is(tPunct, "}") {
			return true
		}
	}
	return false
}
