package game

import (
	"math/rand"
	"sort"
	"time"

	"github.com/zond/godip"
	"github.com/zond/godip/orders"
	"github.com/zond/godip/state"
	"github.com/zond/godip/variants/common"

	"greatpowers/core/bot"
	"greatpowers/core/bot/levels"
)

// Order results in a PhaseReport.
const (
	ResultSuccess      = "success"
	ResultBounce       = "bounce"
	ResultSupportCut   = "supportCut"
	ResultConvoyFailed = "convoyFailed"
	ResultDislodged    = "dislodged"
	ResultInvalid      = "invalid"
	ResultVoid         = "void"
)

// ReportOrder is one adjudicated order.
type ReportOrder struct {
	Nation string   `json:"nation"`
	Order  []string `json:"order"`
	Result string   `json:"result"`
	Detail string   `json:"detail,omitempty"`
}

// MoveView is a successful movement-phase move. Via lists the convoying fleets in path order.
type MoveView struct {
	From   string   `json:"from"`
	To     string   `json:"to"`
	Nation string   `json:"nation"`
	Type   string   `json:"type"`
	Via    []string `json:"via,omitempty"`
}

// BounceView is a province that one or more moves failed to enter.
type BounceView struct {
	Province string   `json:"province"`
	Nations  []string `json:"nations"`
}

// DislodgedReport is a unit dislodged in a movement phase that may now retreat.
type DislodgedReport struct {
	Province string `json:"province"`
	Nation   string `json:"nation"`
	Type     string `json:"type"`
	By       string `json:"by"`
}

// RetreatView is a successful retreat.
type RetreatView struct {
	From string `json:"from"`
	To   string `json:"to"`
}

// SCChange is a supply centre changing owner ("" = unowned).
type SCChange struct {
	Province string `json:"province"`
	From     string `json:"from"`
	To       string `json:"to"`
}

// PhaseSummary is what a save keeps of each resolved phase.
type PhaseSummary struct {
	Phase     PhaseView     `json:"phase"`
	Orders    []ReportOrder `json:"orders"`
	SCChanges []SCChange    `json:"scChanges"`
}

// PhaseReport describes everything that happened in one resolved phase.
type PhaseReport struct {
	Phase      PhaseView         `json:"phase"`
	Orders     []ReportOrder     `json:"orders"`
	Moves      []MoveView        `json:"moves"`
	Bounces    []BounceView      `json:"bounces"`
	Dislodged  []DislodgedReport `json:"dislodged"`
	Retreats   []RetreatView     `json:"retreats"`
	Disbanded  []UnitView        `json:"disbanded"`
	Built      []UnitView        `json:"built"`
	SCChanges  []SCChange        `json:"scChanges"`
	BotThinkMs map[string]int64  `json:"botThinkMs"`
	// Move strengths of a Movement phase (empty in other phases); report only, not history.
	Strengths []MoveStrength   `json:"strengths"`
	Holds     []HoldStrength   `json:"holds"`
	Supports  []SupportOutcome `json:"supports"`
}

// AdvanceView is the output of Advance.
type AdvanceView struct {
	Phases []PhaseReport `json:"phases"`
	State  StateView     `json:"state"`
}

// BotFor returns the bot that plays a level on variant v: "random" is the random bot; "easy"
// and "normal" are the heuristic product bot (core/bot/heuristic); "hard" is the search bot
// (core/bot/search) built on it.
func BotFor(level string, v common.Variant) bot.Bot {
	return levels.New(level, v)
}

// DecisionSeed derives the RNG seed of one bot decision, so no RNG state is ever carried
// between decisions (a loaded game continues identically).
func DecisionSeed(gameSeed int64, ph godip.Phase, nat godip.Nation, level string) int64 {
	return levels.DecisionSeed(gameSeed, ph, nat, level)
}

// Advance resolves the current phase and keeps going through phases that do not need the
// human: empty phases are always auto-resolved; with a human, phases where only bots act are
// resolved too. Without a human it resolves exactly one non-empty phase plus the empty phases
// that follow it.
func (g *Game) Advance() (AdvanceView, error) {
	if g.Finished {
		return AdvanceView{}, Errorf(CodeFinished, "%s", g.ID)
	}
	view := AdvanceView{Phases: []PhaseReport{}}
	resolvedNonEmpty := false
	for {
		empty := g.phaseEmpty()
		rep, err := g.resolvePhase()
		if err != nil {
			return AdvanceView{}, err
		}
		view.Phases = append(view.Phases, rep)
		if !empty {
			resolvedNonEmpty = true
		}
		if g.Finished {
			break
		}
		if g.phaseEmpty() {
			continue
		}
		if g.Human == "" {
			if resolvedNonEmpty {
				break
			}
			continue
		}
		if len(g.LegalTree(g.Human).Tree) > 0 {
			break
		}
	}
	view.State = g.View()
	return view, nil
}

// phaseEmpty reports whether no nation has anything to order. Movement phases always resolve
// as real phases.
func (g *Game) phaseEmpty() bool {
	s := g.State
	if s.Phase().Type() == godip.Movement {
		return false
	}
	for _, n := range g.Entry.SortedNations() {
		if len(g.LegalTree(n).Tree) > 0 {
			return false
		}
	}
	return true
}

// AdvancePhase resolves exactly the current phase, including an empty one.
// Its caller decides which participants to wait for at the next phase.
func (g *Game) AdvancePhase() (PhaseReport, error) {
	if g.Finished {
		return PhaseReport{}, Errorf(CodeFinished, "%s", g.ID)
	}
	return g.resolvePhase()
}

type issuedOrder struct {
	key    godip.Province
	nation godip.Nation
	tokens []string
	adj    godip.Adjudicator
}

func findUnit(m map[godip.Province]godip.Unit, p godip.Province) (godip.Unit, godip.Province, bool) {
	if u, ok := m[p]; ok {
		return u, p, true
	}
	for q, u := range m {
		if q.Super() == p.Super() {
			return u, q, true
		}
	}
	return godip.Unit{}, "", false
}

func copyUnits(m map[godip.Province]godip.Unit) map[godip.Province]godip.Unit {
	res := make(map[godip.Province]godip.Unit, len(m))
	for k, v := range m {
		res[k] = v
	}
	return res
}

// resolvePhase gathers orders (pending submissions, bots for the other nations, godip
// defaults for the rest), adjudicates the phase and reports what happened.
func (g *Game) resolvePhase() (PhaseReport, error) {
	return g.resolve(nil)
}

// resolve is resolvePhase; non-nil recorded replays those orders of a history phase instead
// (no pending orders, no bots), so a replayed phase is reported by the same code.
func (g *Game) resolve(recorded []ReportOrder) (PhaseReport, error) {
	s := g.State
	ph := s.Phase()
	typ := ph.Type()
	rep := PhaseReport{
		Phase: PhaseOf(ph), Orders: []ReportOrder{}, Moves: []MoveView{}, Bounces: []BounceView{},
		Dislodged: []DislodgedReport{}, Retreats: []RetreatView{}, Disbanded: []UnitView{},
		Built: []UnitView{}, SCChanges: []SCChange{}, BotThinkMs: map[string]int64{},
		Strengths: []MoveStrength{}, Holds: []HoldStrength{}, Supports: []SupportOutcome{},
	}
	u0, d0 := copyUnits(s.Units()), copyUnits(s.Dislodgeds())
	sc0 := map[godip.Province]godip.Nation{}
	for p, n := range s.SupplyCenters() {
		sc0[p] = n
	}

	var issued []issuedOrder
	orderMap := map[godip.Province]godip.Adjudicator{}
	used := map[godip.Province]bool{}
	add := func(nat godip.Nation, adj godip.Adjudicator) {
		key := adj.Targets()[0]
		if used[key.Super()] {
			return
		}
		used[key.Super()] = true
		orderMap[key] = adj
		issued = append(issued, issuedOrder{key: key, nation: nat, tokens: OrderTokens(adj), adj: adj})
	}
	for _, o := range recorded {
		adj, err := g.Entry.Variant.Parser.Parse(o.Order)
		if err != nil || adj == nil {
			return PhaseReport{}, Errorf(CodeInternal, "recorded order %v of %s does not parse: %v", o.Order, o.Nation, err)
		}
		add(godip.Nation(o.Nation), adj)
	}
	for _, nat := range g.Entry.SortedNations() {
		if recorded != nil {
			break
		}
		if pending, ok := g.Pending[nat]; ok {
			for _, tokens := range pending {
				adj, err := g.Entry.Variant.Parser.Parse(tokens)
				if err != nil || adj == nil {
					return PhaseReport{}, Errorf(CodeInternal, "pending order %v of %s does not parse: %v", tokens, nat, err)
				}
				add(nat, adj)
			}
			if typ == godip.Movement && nat != g.Human {
				rep.BotThinkMs[string(nat)] = 0
			}
			continue
		}
		if nat == g.Human {
			continue
		}
		if typ != godip.Movement && len(g.LegalTree(nat).Tree) == 0 {
			continue
		}
		level := g.BotLevels[nat]
		rng := rand.New(rand.NewSource(DecisionSeed(g.Seed, ph, nat, level)))
		start := time.Now()
		adjs := BotFor(level, g.Entry.Variant).Orders(s, nat, rng)
		rep.BotThinkMs[string(nat)] = time.Since(start).Milliseconds()
		for _, adj := range adjs {
			add(nat, adj)
		}
	}

	// godip's ForceDisbands list is cumulative; clearing it makes it per phase.
	clear(s.ForceDisbands())
	s.SetOrders(orderMap)
	if err := s.Next(); err != nil {
		return PhaseReport{}, Errorf(CodeInternal, "resolve %s: %v", phaseLabel(PhaseOf(ph)), err)
	}
	resolutions := s.Resolutions()
	applied := s.PreviouslyAppliedOrders()
	// The engine's own standoff record of this phase (cleared at the end of every Retreat
	// phase): a contest that closes the province to retreats, unlike a lost head-on attack.
	_, _, _, _, standoffs, _ := s.Dump()

	var defaults []godip.Province
	for key := range applied {
		if _, ok := orderMap[key]; !ok {
			defaults = append(defaults, key)
		}
	}
	sort.Slice(defaults, func(i, j int) bool { return defaults[i] < defaults[j] })
	for _, key := range defaults {
		adj := applied[key]
		u, _, _ := findUnit(u0, key)
		issued = append(issued, issuedOrder{key: key, nation: u.Nation, tokens: OrderTokens(adj), adj: adj})
	}

	forced := s.ForceDisbands()
	knockedOut := map[godip.Province]bool{}
	if typ == godip.Movement {
		for p := range s.Dislodgeds() {
			knockedOut[p.Super()] = true
		}
		for p := range forced {
			knockedOut[p.Super()] = true
		}
	}

	results := make([]string, len(issued))
	dc := &detailContext{typ: typ, issued: issued, resolutions: resolutions, applied: applied,
		pre: func() *state.State {
			scs := map[godip.Province]godip.Nation{}
			for p, n := range sc0 {
				scs[p] = n
			}
			ords := map[godip.Province]godip.Adjudicator{}
			for p, o := range applied {
				ords[p] = o
			}
			return g.Entry.Variant.Blank(ph).Load(copyUnits(u0), scs, copyUnits(d0),
				map[godip.Province]godip.Province{}, map[godip.Province]map[godip.Province]bool{}, ords)
		}}
	for i, o := range issued {
		// The resolution of an order godip dropped in validation is the validation error.
		err := resolutions[o.key]
		// An order was applied only if godip adjudicated this very order: in a Movement phase
		// godip's Next gives the unit of a dropped order a default Hold under the same key
		// (state.go Next), so key presence is not enough.
		wasApplied := dc.valid(o)
		res := ResultSuccess
		switch {
		case !wasApplied:
			res = ResultInvalid
		case knockedOut[o.key.Super()]:
			res = ResultDislodged
		case err == nil:
		default:
			res = classify(err)
		}
		results[i] = res
		ro := ReportOrder{Nation: string(o.nation), Order: o.tokens, Result: res}
		if err != nil {
			switch e := err.(type) {
			case godip.ErrBounce:
				err = dc.bounce(o, e)
			case godip.ErrSupportBroken:
				err = dc.supportBroken(o, e)
			}
			ro.Detail = err.Error()
		}
		rep.Orders = append(rep.Orders, ro)
	}

	bounces := map[godip.Province]map[godip.Nation]bool{}
	removed := map[godip.Province]UnitView{}
	for i, o := range issued {
		t := o.adj.Targets()
		switch {
		case o.adj.Type() == godip.Move && bounceReported(results[i], resolutions[o.key], s, standoffs, t[0], t[1]):
			dst := t[1].Super()
			if bounces[dst] == nil {
				bounces[dst] = map[godip.Nation]bool{}
			}
			bounces[dst][o.nation] = true
		case results[i] != ResultSuccess:
		case o.adj.Type() == godip.Move && typ == godip.Movement:
			u, _, _ := findUnit(u0, t[0])
			mv := MoveView{From: string(t[0]), To: string(t[1]), Nation: string(u.Nation), Type: string(u.Type)}
			// godip's own test: an army with a land route goes by land unless it must convoy.
			if u.Type == godip.Army && orders.MustConvoy(dc.resolver(), t[0]) {
				mv.Via = convoyPath(s.Graph(), t[0], t[1], issued, results)
			}
			rep.Moves = append(rep.Moves, mv)
		case o.adj.Type() == godip.Move && typ == godip.Retreat:
			rep.Retreats = append(rep.Retreats, RetreatView{From: string(t[0]), To: string(t[1])})
		case o.adj.Type() == godip.Disband:
			src := d0
			if typ == godip.Adjustment {
				src = u0
			}
			if u, p, ok := findUnit(src, t[0]); ok {
				removed[p] = UnitView{Province: string(p), Nation: string(u.Nation), Type: string(u.Type)}
			}
		case o.adj.Type() == godip.Build:
			if u, p, ok := findUnit(s.Units(), t[0]); ok {
				rep.Built = append(rep.Built, UnitView{Province: string(p), Nation: string(u.Nation), Type: string(u.Type)})
			}
		}
	}
	for p := range forced {
		src := u0
		if typ == godip.Retreat {
			src = d0
		}
		if u, q, ok := findUnit(src, p); ok {
			removed[q] = UnitView{Province: string(q), Nation: string(u.Nation), Type: string(u.Type)}
		}
	}
	for _, u := range removed {
		rep.Disbanded = append(rep.Disbanded, u)
	}
	for p, nats := range bounces {
		b := BounceView{Province: string(p)}
		for n := range nats {
			b.Nations = append(b.Nations, string(n))
		}
		sort.Strings(b.Nations)
		rep.Bounces = append(rep.Bounces, b)
	}
	if typ == godip.Movement {
		rep.Strengths, rep.Holds, rep.Supports = dc.strengths()
		// Every unit dislodged in the phase, also one with no retreat (godip's Movement
		// PostProcess force-disbands it, so it is in disbanded and not in Dislodgeds()). by is
		// the source of the successful move into the province: godip's dislodgers miss
		// convoyed attackers, which do not block a retreat to their origin.
		by := map[godip.Province]godip.Province{}
		for _, mv := range rep.Moves {
			by[godip.Province(mv.To).Super()] = godip.Province(mv.From).Super()
		}
		add := func(p godip.Province, u godip.Unit) {
			rep.Dislodged = append(rep.Dislodged, DislodgedReport{
				Province: string(p), Nation: string(u.Nation), Type: string(u.Type), By: string(by[p.Super()]),
			})
		}
		for p, u := range s.Dislodgeds() {
			add(p, u)
		}
		for p := range forced {
			if u, q, ok := findUnit(u0, p); ok {
				add(q, u)
			}
		}
	}
	scProvs := map[godip.Province]bool{}
	for p := range sc0 {
		scProvs[p] = true
	}
	for p := range s.SupplyCenters() {
		scProvs[p] = true
	}
	for p := range scProvs {
		from, to := ownerName(sc0[p]), ownerName(s.SupplyCenters()[p])
		if from != to {
			rep.SCChanges = append(rep.SCChanges, SCChange{Province: string(p), From: from, To: to})
		}
	}
	sortReport(&rep)

	if typ == godip.Movement || typ == godip.Retreat {
		ApplyOccupation(s.Graph(), g.Control, s)
	}
	g.Pending = map[godip.Nation][][]string{}
	g.History = append(g.History, PhaseSummary{Phase: rep.Phase, Orders: rep.Orders, SCChanges: rep.SCChanges})
	g.checkEnd()
	return rep, nil
}

// bounceReported decides whether the move belongs in bounces. Rows labelled bounce keep the
// entries they always had. A dislodged attacker's row joins them only when godip recorded a
// rules-level standoff at the target: a head-on loser does not contest the winner's origin
// (DATC 6.E.1), but two attackers that bounce in an empty province do, even when both are
// dislodged at home (DATC 6.H.6). The raw bounce map over-reports the head-on shapes, so
// the test is the same filtered closure predicate godip applies to retreats, plus the
// vacancy every standoff implies.
func bounceReported(result string, err error, s *state.State, standoffs map[godip.Province]map[godip.Province]bool, src, dst godip.Province) bool {
	if result != ResultBounce {
		if _, ok := err.(godip.ErrBounce); !ok {
			return false
		}
		if result == ResultInvalid {
			return false
		}
		if !standoffs[dst.Super()][src.Super()] || !s.Bounce("", dst) {
			return false
		}
		_, _, occupied := s.Unit(dst)
		return !occupied
	}
	_, ok := err.(godip.ErrBounce)
	return ok
}

func ownerName(n godip.Nation) string {
	if n == godip.Neutral {
		return ""
	}
	return string(n)
}

func classify(err error) string {
	switch err.(type) {
	case godip.ErrBounce:
		return ResultBounce
	case godip.ErrSupportBroken:
		return ResultSupportCut
	case godip.ErrConvoyDislodged:
		return ResultConvoyFailed
	}
	switch err {
	case godip.ErrConvoyParadox, godip.ErrMissingConvoyPath:
		return ResultConvoyFailed
	}
	return ResultVoid
}

// convoyPath orders the fleets that successfully convoyed src→dst along a path from src to dst.
func convoyPath(gr godip.Graph, src, dst godip.Province, issued []issuedOrder, results []string) []string {
	fleets := map[godip.Province]bool{}
	for i, o := range issued {
		t := o.adj.Targets()
		if o.adj.Type() == godip.Convoy && results[i] == ResultSuccess && len(t) == 3 &&
			t[1].Super() == src.Super() && t[2].Super() == dst.Super() {
			fleets[t[0].Super()] = true
		}
	}
	if len(fleets) == 0 {
		return nil
	}
	prev := map[godip.Province]godip.Province{}
	queue := []godip.Province{src.Super()}
	seen := map[godip.Province]bool{src.Super(): true}
	var end godip.Province
	for len(queue) > 0 && end == "" {
		cur := queue[0]
		queue = queue[1:]
		var next []godip.Province
		for _, c := range append([]godip.Province{cur}, gr.Coasts(cur)...) {
			for to := range gr.Edges(c, false) {
				next = append(next, to.Super())
			}
		}
		for _, to := range sortProvinces(dedup(next)) {
			if seen[to] {
				continue
			}
			if to == dst.Super() && cur != src.Super() {
				end = cur
				break
			}
			if fleets[to] {
				seen[to] = true
				prev[to] = cur
				queue = append(queue, to)
			}
		}
	}
	if end == "" {
		var res []string
		for _, p := range sortProvinces(keysOf(fleets)) {
			res = append(res, string(p))
		}
		return res
	}
	var path []string
	for p := end; p != src.Super(); p = prev[p] {
		path = append([]string{string(p)}, path...)
	}
	return path
}

func keysOf(m map[godip.Province]bool) []godip.Province {
	res := make([]godip.Province, 0, len(m))
	for p := range m {
		res = append(res, p)
	}
	return res
}

func sortReport(r *PhaseReport) {
	sort.Slice(r.Orders, func(i, j int) bool {
		a, b := r.Orders[i], r.Orders[j]
		if a.Order[0] != b.Order[0] {
			return a.Order[0] < b.Order[0]
		}
		return a.Nation < b.Nation
	})
	sort.Slice(r.Moves, func(i, j int) bool { return r.Moves[i].From < r.Moves[j].From })
	sort.Slice(r.Bounces, func(i, j int) bool { return r.Bounces[i].Province < r.Bounces[j].Province })
	sort.Slice(r.Dislodged, func(i, j int) bool { return r.Dislodged[i].Province < r.Dislodged[j].Province })
	sort.Slice(r.Retreats, func(i, j int) bool { return r.Retreats[i].From < r.Retreats[j].From })
	sort.Slice(r.Disbanded, func(i, j int) bool { return r.Disbanded[i].Province < r.Disbanded[j].Province })
	sort.Slice(r.Built, func(i, j int) bool { return r.Built[i].Province < r.Built[j].Province })
	sort.Slice(r.SCChanges, func(i, j int) bool { return r.SCChanges[i].Province < r.SCChanges[j].Province })
}

// checkEnd applies the game-end rules after a resolved phase: solo, elimination of the
// human, and the year cap (draw).
func (g *Game) checkEnd() {
	s := g.State
	counts := map[godip.Nation]int{}
	for _, n := range s.SupplyCenters() {
		if n != "" && n != godip.Neutral {
			counts[n]++
		}
	}
	solo := 0
	if g.Entry.Variant.SoloSCCount != nil {
		solo = g.Entry.Variant.SoloSCCount(s)
	}
	if solo > 0 {
		var winners []godip.Nation
		for _, n := range g.Entry.SortedNations() {
			if counts[n] >= solo {
				winners = append(winners, n)
			}
		}
		if len(winners) == 1 {
			g.Winner, g.Finished = winners[0], true
			return
		}
	}
	if g.Human != "" && counts[g.Human] == 0 {
		alive := false
		for _, u := range s.Units() {
			alive = alive || u.Nation == g.Human
		}
		for _, u := range s.Dislodgeds() {
			alive = alive || u.Nation == g.Human
		}
		if !alive {
			g.Finished = true
			return
		}
	}
	if s.Phase().Year() > g.LastYear {
		g.Finished, g.Draw = true, true
	}
}
