package game

import (
	"sort"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
)

// MoveStrength is one Movement-phase move with the strengths godip compared to decide it.
// Attack is the strength against the unit in the target (DATC 4.A.3), Prevent the strength
// against other moves into the same province. In a head-on battle the two moves' Attack
// values are compared. Uncertain marks numbers that do not explain godip's decision (a
// convoy paradox or an unforeseen rule path): the app must not show them.
type MoveStrength struct {
	From       string       `json:"from"`
	To         string       `json:"to"`
	Nation     string       `json:"nation"`
	Attack     int          `json:"attack"`
	Prevent    int          `json:"prevent"`
	HeadOn     bool         `json:"headOn,omitempty"`
	Supports   []string     `json:"supports"`
	NotCounted []NotCounted `json:"notCounted,omitempty"`
	Uncertain  bool         `json:"uncertain,omitempty"`
}

// NotCounted is a successful support left out of a move's Attack.
type NotCounted struct {
	At     string `json:"at"`
	Reason string `json:"reason"`
}

// HoldStrength is the hold strength of a unit that some move attacked.
type HoldStrength struct {
	Province  string   `json:"province"`
	Nation    string   `json:"nation"`
	Hold      int      `json:"hold"`
	Supports  []string `json:"supports"`
	Uncertain bool     `json:"uncertain,omitempty"`
}

// SupportOutcome is what became of one support order.
type SupportOutcome struct {
	At       string   `json:"at"`
	Nation   string   `json:"nation"`
	Unit     string   `json:"unit"`
	To       string   `json:"to,omitempty"`
	Result   string   `json:"result"`
	By       string   `json:"by,omitempty"`
	Reason   string   `json:"reason,omitempty"`
	NotCutBy []NotCut `json:"notCutBy,omitempty"`
}

// NotCut is an attack on a supporter that did not cut its support.
type NotCut struct {
	From   string `json:"from"`
	Reason string `json:"reason"`
}

const (
	SupportCounted    = "counted"
	SupportCut        = "cut"
	SupportDislodged  = "dislodged"
	SupportNotMatched = "notMatched"
	SupportNotCounted = "notCounted"

	ReasonWouldDislodgeOwn    = "wouldDislodgeOwn"
	ReasonFromTarget          = "fromTarget"
	ReasonSameNation          = "sameNation"
	ReasonConvoyFailed        = "convoyFailed"
	ReasonConvoyThroughTarget = "convoyThroughTarget"
)

// strengths reads the finished Movement adjudication through the final resolver and writes
// the numbers godip compared. The rules follow orders/move.go (adjudicateMovementPhase,
// adjudicateAgainstCompetition), orders/hold.go (HoldSupport) and orders/support.go
// (Adjudicate) of the vendored godip; nothing here changes an outcome.
func (c *detailContext) strengths() ([]MoveStrength, []HoldStrength, []SupportOutcome) {
	r := c.resolver()
	type moveRow struct {
		o   issuedOrder
		row MoveStrength
		ok  bool // godip's decision
	}
	var moves []*moveRow
	for _, o := range c.issued {
		if o.adj.Type() == godip.Move && c.valid(o) {
			moves = append(moves, &moveRow{o: o, ok: c.resolutions[o.key] == nil})
		}
	}

	// Successful supports of the move src→dst, by supporter province.
	moveSupports := func(src, dst godip.Province) map[godip.Province]godip.Nation {
		res := map[godip.Province]godip.Nation{}
		r.Find(func(p godip.Province, o godip.Order, u *godip.Unit) bool {
			if o != nil && u != nil && o.Type() == godip.Support && len(o.Targets()) == 3 &&
				o.Targets()[1].Contains(src) && o.Targets()[2].Contains(dst) && r.Resolve(p) == nil {
				res[p] = u.Nation
			}
			return false
		})
		return res
	}
	pathFailed := func(src, dst godip.Province) bool {
		return orders.MustConvoy(r, src) && len((orders.ConvoyPathFinder{ConvoyPathFilter: orders.ConvoyPathFilter{
			Validator: r, Source: src, Destination: dst, ResolveConvoys: true, MinLengthAtDestination: 1,
		}}).Any()) < 2
	}
	// lostHeadOn: godip's H2HDisl test, a successful land move from dst into src by another nation.
	lostHeadOn := func(src, dst godip.Province, nat godip.Nation) bool {
		hit, _, _ := r.Find(func(p godip.Province, o godip.Order, u *godip.Unit) bool {
			return o != nil && u != nil && o.Type() == godip.Move &&
				o.Targets()[1].Super() == src.Super() && o.Targets()[0].Super() == dst.Super() &&
				u.Nation != nat && !orders.MustConvoy(r, o.Targets()[0]) && r.Resolve(p) == nil
		})
		return len(hit) > 0
	}

	notCountedAt := map[godip.Province]bool{}
	for _, m := range moves {
		st := m.o.adj.Targets()
		src, dst := st[0], st[1]
		unit, _, _ := r.Unit(src)
		row := MoveStrength{From: string(src), To: string(dst), Nation: string(unit.Nation), Supports: []string{}}
		sups := moveSupports(src, dst)
		forbidden := c.forbiddenSupporter(st)
		var counted []godip.Province
		for p, n := range sups {
			if forbidden != nil && n == *forbidden {
				row.NotCounted = append(row.NotCounted, NotCounted{At: string(p), Reason: ReasonWouldDislodgeOwn})
				notCountedAt[p.Super()] = true
			} else {
				counted = append(counted, p)
			}
		}
		for _, p := range sortProvinces(counted) {
			row.Supports = append(row.Supports, string(p))
		}
		sort.Slice(row.NotCounted, func(i, j int) bool { return row.NotCounted[i].At < row.NotCounted[j].At })
		if _, _, ok := r.Unit(dst); ok {
			if order, _, ok := r.Order(dst); ok && order.Type() == godip.Move &&
				order.Targets()[1].Super() == src.Super() && !orders.MustConvoy(r, src) && !orders.MustConvoy(r, order.Targets()[0]) {
				row.HeadOn = true
			}
		}
		failed := pathFailed(src, dst)
		switch {
		case failed:
		case forbidden != nil && *forbidden == unit.Nation:
			// godip bounces a move against its own nation's unit that stays.
		default:
			row.Attack = 1 + len(counted)
		}
		// godip's head-on test skips a convoyed move (orders/move.go adjudicateAgainstCompetition).
		if !failed && (orders.MustConvoy(r, src) || !lostHeadOn(src, dst, unit.Nation)) {
			row.Prevent = 1 + len(sups)
		}
		m.row = row
	}

	// Hold strength of every occupied province that a move attacked.
	targets := map[godip.Province]bool{}
	for _, m := range moves {
		targets[m.o.adj.Targets()[1].Super()] = true
	}
	holdOf := map[godip.Province]*HoldStrength{}
	var holds []*HoldStrength
	for p := range targets {
		u, _, ok := r.Unit(p)
		if !ok {
			continue
		}
		h := &HoldStrength{Province: string(p), Nation: string(u.Nation), Supports: []string{}}
		if order, prov, ok := r.Order(p); ok && order.Type() == godip.Move {
			if r.Resolve(prov) != nil {
				h.Hold = 1
			}
		} else {
			var supp []godip.Province
			r.Find(func(q godip.Province, o godip.Order, u *godip.Unit) bool {
				if o != nil && u != nil && o.Type() == godip.Support && q.Super() != p &&
					len(o.Targets()) == 2 && o.Targets()[1].Super() == p && r.Resolve(q) == nil {
					supp = append(supp, q)
				}
				return false
			})
			for _, q := range sortProvinces(supp) {
				h.Supports = append(h.Supports, string(q))
			}
			h.Hold = 1 + len(supp)
		}
		holdOf[p] = h
		holds = append(holds, h)
	}

	// Mark provinces whose numbers do not explain godip's decision. A convoy paradox marks
	// every convoyed move of the phase: hiding numbers is safe, tracing the cycle is not needed.
	uncertain := map[godip.Province]bool{}
	paradox := false
	for _, err := range c.resolutions {
		if err == godip.ErrConvoyParadox {
			paradox = true
		}
	}
	byTarget := map[godip.Province][]*moveRow{}
	for _, m := range moves {
		byTarget[m.o.adj.Targets()[1].Super()] = append(byTarget[m.o.adj.Targets()[1].Super()], m)
	}
	for _, m := range moves {
		st := m.o.adj.Targets()
		dst := st[1].Super()
		if paradox && orders.MustConvoy(r, st[0]) {
			uncertain[dst] = true
		}
		win := m.row.Attack > 0
		if m.row.HeadOn {
			for _, o := range byTarget[st[0].Super()] {
				if o.o.adj.Targets()[0].Super() == dst && o.row.HeadOn && m.row.Attack <= o.row.Attack {
					win = false
				}
			}
		} else if h, ok := holdOf[dst]; ok && m.row.Attack <= h.Hold {
			win = false
		}
		for _, o := range byTarget[dst] {
			if o != m && m.row.Attack <= o.row.Prevent {
				win = false
			}
		}
		if win != m.ok {
			uncertain[dst] = true
		}
	}

	var strengths []MoveStrength
	for _, m := range moves {
		m.row.Uncertain = uncertain[m.o.adj.Targets()[1].Super()]
		strengths = append(strengths, m.row)
	}
	sort.Slice(strengths, func(i, j int) bool { return strengths[i].From < strengths[j].From })
	holdRows := []HoldStrength{}
	for _, h := range holds {
		h.Uncertain = uncertain[godip.Province(h.Province)]
		holdRows = append(holdRows, *h)
	}
	sort.Slice(holdRows, func(i, j int) bool { return holdRows[i].Province < holdRows[j].Province })
	if strengths == nil {
		strengths = []MoveStrength{}
	}
	return strengths, holdRows, c.supportOutcomes(notCountedAt)
}

func (c *detailContext) supportOutcomes(notCountedAt map[godip.Province]bool) []SupportOutcome {
	r := c.resolver()
	res := []SupportOutcome{}
	for _, o := range c.issued {
		if o.adj.Type() != godip.Support || !c.valid(o) {
			continue
		}
		t := o.adj.Targets()
		row := SupportOutcome{At: string(t[0]), Nation: string(o.nation), Unit: string(t[1])}
		if len(t) == 3 {
			row.To = string(t[2])
		}
		supporter, _, _ := r.Unit(t[0])
		// The successful move into the supporter, if any (it is dislodged).
		var dislodger godip.Province
		r.Find(func(p godip.Province, mo godip.Order, u *godip.Unit) bool {
			if mo != nil && u != nil && mo.Type() == godip.Move && mo.Targets()[1].Super() == t[0].Super() &&
				u.Nation != supporter.Nation && r.Resolve(p) == nil {
				dislodger = mo.Targets()[0]
			}
			return false
		})
		err := c.resolutions[o.key]
		switch e := err.(type) {
		case nil:
			row.Result = SupportCounted
			if notCountedAt[t[0].Super()] {
				row.Result, row.Reason = SupportNotCounted, ReasonWouldDislodgeOwn
			}
		case godip.ErrSupportBroken:
			if dislodger != "" {
				row.Result, row.By = SupportDislodged, string(dislodger)
			} else {
				row.Result, row.By = SupportCut, string(c.supportBroken(o, e).Province)
			}
		default:
			row.Result = SupportNotMatched
		}
		// Attacks on the supporter that did not cut, in godip's filter order (orders/support.go).
		var cutters []godip.Province
		if row.Result == SupportCut {
			cutters = append(cutters, godip.Province(row.By))
		}
		var atk []godip.Province
		reason := map[godip.Province]string{}
		r.Find(func(p godip.Province, mo godip.Order, u *godip.Unit) bool {
			if mo == nil || u == nil || mo.Type() != godip.Move || mo.Targets()[1].Super() != t[0].Super() {
				return false
			}
			src := mo.Targets()[0]
			if src.Super() == dislodger.Super() && dislodger != "" || (row.Result == SupportCut && src.Super() == godip.Province(row.By).Super()) {
				return false
			}
			switch {
			case u.Nation == supporter.Nation:
				reason[src] = ReasonSameNation
			case len(t) == 3 && src.Super() == t[2].Super():
				reason[src] = ReasonFromTarget
			case len(t) == 3 && throughTarget(r, t, p, mo):
				reason[src] = ReasonConvoyThroughTarget
			default:
				if _, err := orders.AnyMovePossible(r, u.Type, src, mo.Targets()[1], u.Type == godip.Army, true, true); err != nil {
					reason[src] = ReasonConvoyFailed
				} else {
					return false // a cutter godip did not name
				}
			}
			atk = append(atk, src)
			return false
		})
		for _, p := range sortProvinces(atk) {
			row.NotCutBy = append(row.NotCutBy, NotCut{From: string(p), Reason: reason[p]})
		}
		res = append(res, row)
	}
	sort.Slice(res, func(i, j int) bool { return res[i].At < res[j].At })
	return res
}

// throughTarget is godip's exception in orders/support.go: a convoyed attack whose only
// convoy path passes through the province the support is aimed at does not cut it.
func throughTarget(r godip.Resolver, t []godip.Province, p godip.Province, mo godip.Order) bool {
	supported, _, found := r.Order(t[1])
	if _, _, unit := r.Unit(t[1]); !unit || !found {
		return false
	}
	if supported.Type() != godip.Move || supported.Targets()[1] != t[2] || !orders.MustConvoy(r, p) {
		return false
	}
	return len((orders.ConvoyPathFinder{ConvoyPathFilter: orders.ConvoyPathFilter{
		Validator: r, Source: mo.Targets()[0], Destination: mo.Targets()[1],
		VerifyConvoyOrders: true, AvoidProvince: &t[2],
	}}).Any()) == 0
}
