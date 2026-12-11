package game

import (
	"reflect"
	"strings"
	"testing"

	"github.com/zond/godip"

	"greatpowers/core/variants"
)

// craftedGame loads a classical Spring 1901 Movement save whose units are replaced by units.
func craftedGame(t *testing.T, human string, units map[string]SaveUnit) *Game {
	t.Helper()
	f := newClassical(t, human).Save()
	f.Units = units
	e, _ := variants.Get("classical")
	g, err := FromSave("g1", e, f)
	if err != nil {
		t.Fatal(err)
	}
	return g
}

func ordersBySource(rep PhaseReport) map[string][]ReportOrder {
	res := map[string][]ReportOrder{}
	for _, o := range rep.Orders {
		res[o.Order[0]] = append(res[o.Order[0]], o)
	}
	return res
}

// A Movement order that godip drops in validation is reported as invalid, with godip's reason
// as detail. godip's Next deletes it and gives the unit a default Hold under the same province
// key, so the key alone made the order look applied (it was reported as void or convoyFailed).
// Such an order only reaches Advance by bypassing Submit and the Load checks, as here.
func TestAdvanceReportsInvalidMovementOrder(t *testing.T) {
	g := craftedGame(t, "England", map[string]SaveUnit{
		"lvp": {"England", "Army"}, "edi": {"England", "Fleet"}, "lon": {"England", "Fleet"},
		"mos": {"Russia", "Army"},
	})
	g.Pending[godip.England] = [][]string{
		{"lvp", "Move", "mos"}, // not adjacent
		{"edi", "Move", "lon"}, // not adjacent
		{"lon", "Move", "nth"}, // legal
		{"wal", "Hold"},        // no unit
	}
	g.Pending[godip.Russia] = [][]string{{"mos", "Hold"}}
	view, err := g.Advance()
	if err != nil {
		t.Fatal(err)
	}
	rep := view.Phases[0]
	by := ordersBySource(rep)
	for _, src := range []string{"lvp", "edi", "wal"} {
		o := by[src]
		if len(o) != 1 || o[0].Result != ResultInvalid || o[0].Detail == "" {
			t.Fatalf("%s: %+v, want one invalid order with godip's reason", src, o)
		}
	}
	if o := by["lon"]; len(o) != 1 || o[0].Result != ResultSuccess {
		t.Fatalf("lon: %+v", o)
	}
	if want := []MoveView{{From: "lon", To: "nth", Nation: "England", Type: "Fleet"}}; !reflect.DeepEqual(rep.Moves, want) {
		t.Fatalf("moves %+v, want %+v", rep.Moves, want)
	}
	// The units with invalid orders held.
	got := map[string]string{}
	for _, u := range view.State.Units {
		got[u.Province] = u.Nation + " " + u.Type
	}
	want := map[string]string{"lvp": "England Army", "edi": "England Fleet", "nth": "England Fleet", "mos": "Russia Army"}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("units %v, want %v", got, want)
	}
	if len(g.History[0].Orders) != len(rep.Orders) || g.History[0].Orders[1].Result != rep.Orders[1].Result {
		t.Fatalf("history %+v differs from the report %+v", g.History[0].Orders, rep.Orders)
	}
}

// PhaseReport.dislodged names every dislodged unit and its attacker: also a unit with no
// retreat (godip removes it in the same phase, so it is in disbanded and not in State) and a
// unit dislodged by a convoyed army (godip records no dislodger for it).
func TestDislodgedReportNamesEveryAttacker(t *testing.T) {
	g := craftedGame(t, "Russia", map[string]SaveUnit{
		// Convoyed attack on nwy: the Russian army can retreat (fin, stp).
		"yor": {"England", "Army"}, "nth": {"England", "Fleet"}, "ska": {"England", "Fleet"},
		"nwy": {"Russia", "Army"},
		// Attack on den with no retreat: kie is held, swe is the attacker's origin.
		"swe": {"Germany", "Army"}, "bal": {"Germany", "Fleet"}, "kie": {"Germany", "Army"},
		"den": {"Italy", "Army"},
	})
	g.Pending[godip.England] = [][]string{{"yor", "MoveViaConvoy", "nwy"}, {"nth", "Convoy", "yor", "nwy"}, {"ska", "Support", "yor", "nwy"}}
	g.Pending[godip.Russia] = [][]string{{"nwy", "Hold"}}
	g.Pending[godip.Germany] = [][]string{{"swe", "Move", "den"}, {"bal", "Support", "swe", "den"}, {"kie", "Hold"}}
	g.Pending[godip.Italy] = [][]string{{"den", "Hold"}}
	view, err := g.Advance()
	if err != nil {
		t.Fatal(err)
	}
	rep := view.Phases[0]
	wantD := []DislodgedReport{
		{Province: "den", Nation: "Italy", Type: "Army", By: "swe"},
		{Province: "nwy", Nation: "Russia", Type: "Army", By: "yor"},
	}
	if !reflect.DeepEqual(rep.Dislodged, wantD) {
		t.Fatalf("dislodged %+v, want %+v", rep.Dislodged, wantD)
	}
	if want := []UnitView{{Province: "den", Nation: "Italy", Type: "Army"}}; !reflect.DeepEqual(rep.Disbanded, want) {
		t.Fatalf("disbanded %+v, want %+v", rep.Disbanded, want)
	}
	// State keeps only the unit that may retreat, with godip's attackerFrom ("" after a convoy).
	if want := []DislodgedView{{Province: "nwy", Nation: "Russia", Type: "Army", AttackerFrom: ""}}; !reflect.DeepEqual(view.State.Dislodged, want) {
		t.Fatalf("state dislodged %+v, want %+v", view.State.Dislodged, want)
	}
	if !strings.HasPrefix(phaseLabel(view.State.Phase), "Spring 1901 Retreat") {
		t.Fatalf("stopped at %v", view.State.Phase)
	}
}

// moves[].via names fleets only when godip convoyed the army. An army ordered via convoy with
// no convoy path but with a land route moves by land (2000 rules, DATC 6.G.8); a successful
// foreign Convoy order off that path made convoyPath list its fleet, so the turn animation
// drew the army through bal. From a bot game (classical, random bots, seed 6, Spring 1913).
func TestMoveViaNamesOnlyFleetsThatConvoyed(t *testing.T) {
	g := craftedGame(t, "England", map[string]SaveUnit{
		"stp": {"Germany", "Army"}, "bot": {"Germany", "Fleet"}, "bal": {"Russia", "Fleet"},
		"wal": {"England", "Army"}, "eng": {"England", "Fleet"},
		"bre": {"France", "Army"}, "mid": {"France", "Fleet"},
	})
	g.Pending[godip.Germany] = [][]string{{"stp", "MoveViaConvoy", "fin"}, {"bot", "Hold"}}
	g.Pending[godip.Russia] = [][]string{{"bal", "Convoy", "stp", "fin"}}
	// Controls: an own fleet convoys an army with a land route (godip, DATC 4.A.3), and a
	// plain convoy.
	g.Pending[godip.England] = [][]string{{"wal", "Move", "lon"}, {"eng", "Convoy", "wal", "lon"}}
	g.Pending[godip.France] = [][]string{{"bre", "MoveViaConvoy", "spa"}, {"mid", "Convoy", "bre", "spa"}}
	view, err := g.Advance()
	if err != nil {
		t.Fatal(err)
	}
	got := map[string][]string{}
	for _, mv := range view.Phases[0].Moves {
		got[mv.From+">"+mv.To] = mv.Via
	}
	want := map[string][]string{"stp>fin": nil, "wal>lon": {"eng"}, "bre>spa": {"mid"}}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("via %v, want %v", got, want)
	}

	// Control: an army ordered via convoy with a land route goes by a foreign convoy on a path.
	g = craftedGame(t, "England", map[string]SaveUnit{"pru": {"Germany", "Army"}, "bal": {"Russia", "Fleet"}})
	g.Pending[godip.Germany] = [][]string{{"pru", "MoveViaConvoy", "lvn"}}
	g.Pending[godip.Russia] = [][]string{{"bal", "Convoy", "pru", "lvn"}}
	view, err = g.Advance()
	if err != nil {
		t.Fatal(err)
	}
	if mv := view.Phases[0].Moves; len(mv) != 1 || !reflect.DeepEqual(mv[0].Via, []string{"bal"}) {
		t.Fatalf("moves %+v, want pru>lvn via [bal]", mv)
	}
}
