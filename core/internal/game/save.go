package game

import (
	"fmt"
	"sort"

	"github.com/zond/godip"

	"greatpowers/core/variants"
)

// SaveFormat is the save format version written by Save and reported by Version() as
// saveFormat. It is the only place that defines the number.
const SaveFormat = 1

// SaveUnit is a unit inside a save, keyed by its province.
type SaveUnit struct {
	Nation string `json:"nation"`
	Type   string `json:"type"`
}

// SaveFile is the save JSON (format version 1).
type SaveFile struct {
	Version       int                        `json:"version"`
	Variant       string                     `json:"variant"`
	Seed          int64                      `json:"seed"`
	Human         string                     `json:"human"`
	BotLevels     map[string]string          `json:"botLevels"`
	Phase         PhaseView                  `json:"phase"`
	Units         map[string]SaveUnit        `json:"units"`
	SupplyCenters map[string]string          `json:"supplyCenters"`
	Dislodgeds    map[string]SaveUnit        `json:"dislodgeds"`
	Dislodgers    map[string]string          `json:"dislodgers"`
	Bounces       map[string]map[string]bool `json:"bounces"`
	Control       map[string]string          `json:"control"`
	PendingOrders map[string][][]string      `json:"pendingOrders"`
	History       []PhaseSummary             `json:"history"`
	Winner        string                     `json:"winner"`
	Finished      bool                       `json:"finished"`
	Draw          bool                       `json:"draw"`
}

// Save dumps the game into the save format.
func (g *Game) Save() SaveFile {
	units, scs, dislodgeds, dislodgers, bounces, _ := g.State.Dump()
	ph := PhaseOf(g.State.Phase())
	f := SaveFile{
		Version: SaveFormat, Variant: g.Entry.ID, Seed: g.Seed, Human: string(g.Human),
		BotLevels: map[string]string{}, Phase: ph,
		Units: map[string]SaveUnit{}, SupplyCenters: map[string]string{}, Dislodgeds: map[string]SaveUnit{},
		Dislodgers: map[string]string{}, Bounces: map[string]map[string]bool{}, Control: map[string]string{},
		PendingOrders: map[string][][]string{}, History: g.History,
		Winner: string(g.Winner), Finished: g.Finished, Draw: g.Draw,
	}
	if f.History == nil {
		f.History = []PhaseSummary{}
	}
	for n, l := range g.BotLevels {
		f.BotLevels[string(n)] = l
	}
	for p, u := range units {
		f.Units[string(p)] = SaveUnit{Nation: string(u.Nation), Type: string(u.Type)}
	}
	for p, n := range scs {
		f.SupplyCenters[string(p)] = string(n)
	}
	for p, u := range dislodgeds {
		f.Dislodgeds[string(p)] = SaveUnit{Nation: string(u.Nation), Type: string(u.Type)}
	}
	for a, v := range dislodgers {
		f.Dislodgers[string(a)] = string(v)
	}
	for dst, srcs := range bounces {
		m := map[string]bool{}
		for src, on := range srcs {
			m[string(src)] = on
		}
		f.Bounces[string(dst)] = m
	}
	for p, n := range g.Control {
		f.Control[string(p)] = string(n)
	}
	for n, list := range g.Pending {
		cp := append([][]string(nil), list...)
		sort.Slice(cp, func(i, j int) bool { return cp[i][0] < cp[j][0] })
		f.PendingOrders[string(n)] = cp
	}
	return f
}

// checkPhase accepts only a phase the variant's phase sequence reaches from its start phase
// up to the first phase after lastYear. That first phase after the cap is where a finished
// game stops (draw, or a solo in the last Adjustment), so it needs finished = true.
func checkPhase(start godip.Phase, lastYear int, f SaveFile) error {
	want := f.Phase
	bad := func(why string) error {
		if why != "" {
			why = ": " + why
		}
		return Errorf(CodeSave, "bad phase %s %d %s%s", want.Season, want.Year, want.Type, why)
	}
	// No upper year bound here: the first phase after the cap may lie several years past it
	// (Hundred advances 5 years per turn), and the walk below accepts exactly that phase.
	if want.Year < start.Year() {
		return bad("")
	}
	// The step cap only guards against a variant whose phases never advance the year.
	p := start
	for i := 0; i < 64*(lastYear-start.Year()+2); i, p = i+1, p.Next() {
		if p.Year() > lastYear {
			if PhaseOf(p) != want {
				return bad("")
			}
			if !f.Finished {
				return bad(fmt.Sprintf("after the last year %d, but the game is not finished", lastYear))
			}
			return nil
		}
		if PhaseOf(p) == want {
			return nil
		}
	}
	return bad("")
}

// FromSave restores a game from a decoded save. Null maps are treated as empty, because
// godip panics later on nil maps.
func FromSave(id string, e *variants.Entry, f SaveFile) (*Game, error) {
	human := godip.Nation(f.Human)
	if human != "" && !e.HasNation(human) {
		return nil, Errorf(CodeUnknownNation, "%s", f.Human)
	}
	levels := map[godip.Nation]string{}
	for n, l := range f.BotLevels {
		if !e.HasNation(godip.Nation(n)) {
			return nil, Errorf(CodeUnknownNation, "%s", n)
		}
		if !ValidLevel(l) {
			return nil, Errorf(CodeBadConfig, "botLevels[%s] %q", n, l)
		}
		if godip.Nation(n) != human {
			levels[godip.Nation(n)] = l
		}
	}
	for _, n := range e.Variant.Nations {
		if _, ok := levels[n]; !ok && n != human {
			levels[n] = DefaultLevel
		}
	}
	start, err := StartState(e)
	if err != nil {
		return nil, err
	}
	lastYear := e.EffectiveLastYear(start.Phase().Year())
	if err := checkPhase(start.Phase(), lastYear, f); err != nil {
		return nil, err
	}
	if err := checkSaveContent(e, f); err != nil {
		return nil, err
	}
	units := map[godip.Province]godip.Unit{}
	for p, u := range f.Units {
		units[godip.Province(p)] = godip.Unit{Type: godip.UnitType(u.Type), Nation: godip.Nation(u.Nation)}
	}
	scs := map[godip.Province]godip.Nation{}
	for p, n := range f.SupplyCenters {
		scs[godip.Province(p)] = godip.Nation(n)
	}
	dislodgeds := map[godip.Province]godip.Unit{}
	for p, u := range f.Dislodgeds {
		dislodgeds[godip.Province(p)] = godip.Unit{Type: godip.UnitType(u.Type), Nation: godip.Nation(u.Nation)}
	}
	dislodgers := map[godip.Province]godip.Province{}
	for a, v := range f.Dislodgers {
		dislodgers[godip.Province(a)] = godip.Province(v)
	}
	bounces := map[godip.Province]map[godip.Province]bool{}
	for dst, srcs := range f.Bounces {
		m := map[godip.Province]bool{}
		for src, on := range srcs {
			m[godip.Province(src)] = on
		}
		bounces[godip.Province(dst)] = m
	}
	ph := e.Variant.Phase(f.Phase.Year, godip.Season(f.Phase.Season), godip.PhaseType(f.Phase.Type))
	s := e.Variant.Blank(ph).Load(units, scs, dislodgeds, dislodgers, bounces, map[godip.Province]godip.Adjudicator{})
	control := map[godip.Province]godip.Nation{}
	for p, n := range f.Control {
		control[godip.Province(p)] = godip.Nation(n)
	}
	for n := range f.PendingOrders {
		if !e.HasNation(godip.Nation(n)) {
			return nil, Errorf(CodeUnknownNation, "%s", n)
		}
	}
	history := f.History
	if history == nil {
		history = []PhaseSummary{}
	}
	g := &Game{
		ID: id, Entry: e, Seed: f.Seed, Human: human, BotLevels: levels, State: s,
		Control: control, Pending: map[godip.Nation][][]string{}, LastYear: lastYear,
		History: history, Winner: godip.Nation(f.Winner), Finished: f.Finished, Draw: f.Draw,
	}
	// Pending orders pass the same checks as Submit, so Advance only ever sees orders that
	// were legal in this exact position.
	for _, n := range sortedKeys(f.PendingOrders) {
		for _, r := range g.Submit(godip.Nation(n), f.PendingOrders[n]).Results {
			if !r.OK {
				return nil, Errorf(CodeSave, "pendingOrders[%s]: %s", n, r.Error)
			}
		}
	}
	return g, nil
}

func sortedKeys[V any](m map[string]V) []string {
	ks := make([]string, 0, len(m))
	for k := range m {
		ks = append(ks, k)
	}
	sort.Strings(ks)
	return ks
}

// checkSaveContent rejects saves whose units, supply centres, dislodgements, bounces, control
// or winner do not fit the variant, so a hand-edited file fails on Load with a save: error
// instead of failing later inside godip. Keys are checked in sorted order, so the reported
// error does not depend on map order.
func checkSaveContent(e *variants.Entry, f SaveFile) error {
	graph := e.Variant.Graph()
	nation := func(n string) bool { return e.HasNation(godip.Nation(n)) }
	isNeutralGarrison := func(p godip.Province, n string) bool {
		return n == string(godip.Neutral) && e.NeutralGarrison != nil && e.NeutralGarrison(p)
	}
	checkUnits := func(field string, units map[string]SaveUnit) error {
		taken := map[godip.Province]bool{}
		for _, p := range sortedKeys(units) {
			u, prov := units[p], godip.Province(p)
			switch {
			case !graph.Has(prov):
				return Errorf(CodeSave, "%s[%s]: unknown province %s", field, p, p)
			case u.Type != string(godip.Army) && u.Type != string(godip.Fleet):
				return Errorf(CodeSave, "%s[%s]: unknown unit type %q", field, p, u.Type)
			case !nation(u.Nation) && !(field == "units" && u.Type == string(godip.Army) && isNeutralGarrison(prov, u.Nation)):
				return Errorf(CodeSave, "%s[%s]: unknown nation %q", field, p, u.Nation)
			case u.Type == string(godip.Army) && !graph.Flags(prov)[godip.Land]:
				return Errorf(CodeSave, "%s[%s]: an Army cannot stand on %s", field, p, p)
			case u.Type == string(godip.Fleet) && !graph.Flags(prov)[godip.Sea]:
				return Errorf(CodeSave, "%s[%s]: a Fleet cannot stand on %s", field, p, p)
			case taken[prov.Super()]:
				return Errorf(CodeSave, "%s[%s]: second unit in %s", field, p, prov.Super())
			}
			taken[prov.Super()] = true
		}
		return nil
	}
	if err := checkUnits("units", f.Units); err != nil {
		return err
	}
	if err := checkUnits("dislodgeds", f.Dislodgeds); err != nil {
		return err
	}
	for _, p := range sortedKeys(f.SupplyCenters) {
		n := f.SupplyCenters[p]
		if prov := godip.Province(p); prov.Super() != prov || graph.SC(prov) == nil {
			return Errorf(CodeSave, "supplyCenters[%s]: not a supply center", p)
		}
		// Ordinary unowned centres are absent. Standing garrisons retain their neutral owner until captured.
		if !nation(n) && !isNeutralGarrison(godip.Province(p), n) {
			return Errorf(CodeSave, "supplyCenters[%s]: unknown nation %q", p, n)
		}
	}
	if len(f.Dislodgeds) > 0 && f.Phase.Type != string(godip.Retreat) {
		return Errorf(CodeSave, "dislodgeds: only a Retreat phase has dislodged units, not %s", f.Phase.Type)
	}
	// godip clears dislodgers only at the end of the Retreat phase. A unit dislodged with no
	// retreat is removed in Movement, but its dislodgers entry stays, so a victim without a
	// dislodged unit is legitimate and must not be refused.
	for _, a := range sortedKeys(f.Dislodgers) {
		v := f.Dislodgers[a]
		for _, p := range []string{a, v} {
			if !graph.Has(godip.Province(p)) {
				return Errorf(CodeSave, "dislodgers[%s]: unknown province %s", a, p)
			}
		}
		if godip.Province(a).Super() == godip.Province(v).Super() {
			return Errorf(CodeSave, "dislodgers[%s]: attacker and dislodged unit in the same province", a)
		}
	}
	if len(f.Dislodgers) > 0 && f.Phase.Type != string(godip.Retreat) {
		return Errorf(CodeSave, "dislodgers: only a Retreat phase has dislodgers, not %s", f.Phase.Type)
	}
	for _, dst := range sortedKeys(f.Bounces) {
		for _, p := range append([]string{dst}, sortedKeys(f.Bounces[dst])...) {
			if !graph.Has(godip.Province(p)) {
				return Errorf(CodeSave, "bounces[%s]: unknown province %s", dst, p)
			}
		}
	}
	// control holds only the cosmetic owner of non-SC land provinces; SCs follow ownership.
	for _, p := range sortedKeys(f.Control) {
		prov := godip.Province(p)
		if !graph.Has(prov) {
			return Errorf(CodeSave, "control[%s]: unknown province %s", p, p)
		}
		if prov.Super() != prov || graph.SC(prov) != nil || ProvinceKind(graph, prov) == KindSea {
			return Errorf(CodeSave, "control[%s]: not a non-SC land province", p)
		}
		if !nation(f.Control[p]) {
			return Errorf(CodeSave, "control[%s]: unknown nation %q", p, f.Control[p])
		}
	}
	if f.Winner != "" && !nation(f.Winner) {
		return Errorf(CodeSave, "winner: unknown nation %q", f.Winner)
	}
	if f.Winner != "" && !f.Finished {
		return Errorf(CodeSave, "winner: %s, but the game is not finished", f.Winner)
	}
	return nil
}
