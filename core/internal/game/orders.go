package game

import (
	"fmt"
	"sort"
	"strings"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
)

// OrderTree is the normalised tree of legal orders: each key is one token, a leaf is an
// empty object, and every root-to-leaf path is one order token list [src, type, ...].
type OrderTree map[string]OrderTree

// TreeView is the output of LegalOrders.
type TreeView struct {
	Nation      string    `json:"nation"`
	Phase       PhaseView `json:"phase"`
	MaxOrders   int       `json:"maxOrders"`
	MustDisband int       `json:"mustDisband"`
	Tree        OrderTree `json:"tree"`
}

func (t OrderTree) insert(tokens []string) {
	node := t
	for _, tok := range tokens {
		next, ok := node[tok]
		if !ok {
			next = OrderTree{}
			node[tok] = next
		}
		node = next
	}
}

// Has reports whether tokens is exactly one root-to-leaf path.
func (t OrderTree) Has(tokens []string) bool {
	if len(tokens) == 0 {
		return false
	}
	node := t
	for _, tok := range tokens {
		next, ok := node[tok]
		if !ok {
			return false
		}
		node = next
	}
	return len(node) == 0
}

// Paths lists every root-to-leaf path in sorted order.
func (t OrderTree) Paths() [][]string {
	var res [][]string
	var walk func(n OrderTree, prefix []string)
	walk = func(n OrderTree, prefix []string) {
		if len(n) == 0 {
			if len(prefix) > 0 {
				res = append(res, append([]string(nil), prefix...))
			}
			return
		}
		ks := make([]string, 0, len(n))
		for k := range n {
			ks = append(ks, k)
		}
		sort.Strings(ks)
		for _, k := range ks {
			walk(n[k], append(prefix, k))
		}
	}
	walk(t, nil)
	return res
}

func sortedOptionKeys(o godip.Options) []godip.OptionValue {
	keys := make([]godip.OptionValue, 0, len(o))
	for k := range o {
		keys = append(keys, k)
	}
	sort.Slice(keys, func(i, j int) bool { return fmt.Sprint(keys[i]) < fmt.Sprint(keys[j]) })
	return keys
}

// NormalizeOptions turns godip Options (keyed province → type → src → targets, with
// FilteredOptionValue wrappers in adjustment phases) into an OrderTree rooted at the source.
func NormalizeOptions(opts godip.Options) OrderTree {
	tree := OrderTree{}
	var walk func(o godip.Options, root string, path []godip.OptionValue)
	walk = func(o godip.Options, root string, path []godip.OptionValue) {
		if len(o) == 0 {
			if len(path) > 0 {
				tree.insert(srcFirst(root, path))
			}
			return
		}
		for _, k := range sortedOptionKeys(o) {
			v := k
			if f, ok := k.(godip.FilteredOptionValue); ok {
				v = f.Value
			}
			walk(o[k], root, append(path[:len(path):len(path)], v))
		}
	}
	for _, root := range sortedOptionKeys(opts) {
		walk(opts[root], fmt.Sprint(root), nil)
	}
	return tree
}

// srcFirst moves the SrcProvince token to the front, as godip's parser expects. godip puts
// it after the order type (moves) or after the unit type (builds).
func srcFirst(root string, path []godip.OptionValue) []string {
	src := ""
	rest := make([]string, 0, len(path))
	for _, v := range path {
		if p, ok := v.(godip.SrcProvince); ok && src == "" {
			src = string(p)
			continue
		}
		rest = append(rest, fmt.Sprint(v))
	}
	if src == "" {
		src = root
	}
	return append([]string{src}, rest...)
}

// LegalTree returns the nation's normalised legal orders for the current phase.
func (g *Game) LegalTree(nation godip.Nation) TreeView {
	s := g.State
	v := TreeView{Nation: string(nation), Phase: PhaseOf(s.Phase()), Tree: OrderTree{}}
	if g.Finished {
		return v
	}
	v.Tree = NormalizeOptions(s.Phase().Options(s, nation))
	roots := map[godip.Province]bool{}
	for r := range v.Tree {
		roots[godip.Province(r).Super()] = true
	}
	switch s.Phase().Type() {
	case godip.Adjustment:
		_, _, balance := orders.AdjustmentStatus(s, nation)
		switch {
		case balance > 0:
			v.MaxOrders = min(balance, len(roots))
		case balance < 0:
			v.MustDisband = -balance
			v.MaxOrders = -balance
		}
		if v.MaxOrders == 0 {
			v.Tree = OrderTree{}
		}
	default:
		v.MaxOrders = len(roots)
	}
	return v
}

// OrderTokens renders a godip order as the token list its parser accepts.
func OrderTokens(o godip.Order) []string {
	t := o.Targets()
	res := []string{string(t[0]), string(o.DisplayType())}
	switch o.Type() {
	case godip.Build:
		fields := strings.Fields(fmt.Sprint(o))
		res = append(res, fields[len(fields)-1])
	case godip.Support:
		if len(t) == 2 {
			res = append(res, string(t[1]), string(t[1]))
		} else {
			res = append(res, string(t[1]), string(t[2]))
		}
	default:
		for _, p := range t[1:] {
			res = append(res, string(p))
		}
	}
	return res
}

// OrderResult is one entry of the Submit output.
type OrderResult struct {
	Order []string `json:"order"`
	OK    bool     `json:"ok"`
	Error string   `json:"error,omitempty"`
}

// SubmitView is the output of Submit.
type SubmitView struct {
	Results  []OrderResult `json:"results"`
	Accepted int           `json:"accepted"`
}

// Submit checks every order against the legal tree, keeps the accepted ones as the nation's
// pending orders for this phase (replacing earlier ones) and reports a result per order.
func (g *Game) Submit(nation godip.Nation, list [][]string) SubmitView {
	tv := g.LegalTree(nation)
	typ := g.State.Phase().Type()
	view := SubmitView{Results: []OrderResult{}}
	used := map[godip.Province]bool{}
	var accepted [][]string
	for _, o := range list {
		tokens := append([]string{}, o...)
		res := OrderResult{Order: tokens}
		switch {
		case !tv.Tree.Has(tokens):
			res.Error = Errorf(CodeIllegalOrder, "%s is not a legal order for %s in %s", strings.Join(tokens, " "), nation, phaseLabel(tv.Phase)).Error()
		case used[godip.Province(tokens[0]).Super()]:
			res.Error = Errorf(CodeDuplicateOrder, "%s already has an order", godip.Province(tokens[0]).Super()).Error()
		case typ == godip.Adjustment && len(accepted) >= tv.MaxOrders:
			code := CodeTooManyBuilds
			if tv.MustDisband > 0 {
				code = CodeTooManyDisbands
			}
			res.Error = Errorf(code, "at most %d order(s) allowed", tv.MaxOrders).Error()
		default:
			res.OK = true
			used[godip.Province(tokens[0]).Super()] = true
			accepted = append(accepted, tokens)
			view.Accepted++
		}
		view.Results = append(view.Results, res)
	}
	if len(accepted) == 0 {
		delete(g.Pending, nation)
	} else {
		g.Pending[nation] = accepted
	}
	return view
}

func phaseLabel(p PhaseView) string {
	return fmt.Sprintf("%s %d %s", p.Season, p.Year, p.Type)
}
