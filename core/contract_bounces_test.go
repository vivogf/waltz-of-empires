package core_test

import (
	"testing"
)

// Two supported attacks dislodge both armies that bounce each other in an empty province
// (DATC 6.H.6: dislodged units still contest the province they attacked, so neither army may
// retreat there). The order rows read "dislodged", but the standoff is still a bounce, and the
// report must list it: the app draws its standoff marker from bounces alone.
func TestBouncesListAStandoffOfDislodgedAttackers(t *testing.T) {
	id, _ := crafted(t, func(save map[string]any) {
		save["human"] = "Austria"
		save["units"] = map[string]any{
			"vie": unit("Austria", "Army"),
			"mun": unit("Germany", "Army"),
			"bud": unit("Russia", "Army"),
			"gal": unit("Russia", "Army"),
			"ruh": unit("France", "Army"),
			"bur": unit("France", "Army"),
		}
	})
	// Austria is the human: the Advance stops at its Retreat phase.
	submit(t, id, "Austria", [][]string{{"vie", "Move", "tyr"}})
	submit(t, id, "Germany", [][]string{{"mun", "Move", "tyr"}})
	submit(t, id, "Russia", [][]string{{"bud", "Move", "vie"}, {"gal", "Support", "bud", "vie"}})
	submit(t, id, "France", [][]string{{"ruh", "Move", "mun"}, {"bur", "Support", "ruh", "mun"}})
	rep := callObj(t, "Advance", id)["phases"].([]any)[0].(map[string]any)

	results := map[string]string{}
	for _, o := range list(rep["orders"]) {
		m := o.(map[string]any)
		results[m["order"].([]any)[0].(string)] = m["result"].(string)
	}
	for _, src := range []string{"vie", "mun"} {
		if results[src] != "dislodged" {
			t.Fatalf("%s reads %q, want dislodged", src, results[src])
		}
	}
	var tyr []string
	for _, b := range list(rep["bounces"]) {
		m := b.(map[string]any)
		if m["province"].(string) == "tyr" {
			for _, n := range list(m["nations"]) {
				tyr = append(tyr, n.(string))
			}
		}
	}
	if len(tyr) != 2 {
		t.Fatalf("bounces has no standoff in tyr (got %v); the contested province is lost to the app", list(rep["bounces"]))
	}
}

// A head-on loser that is dislodged does not contest the winner's origin: the province stays
// open to retreats (DATC 6.E.1), so the report must not list it as a standoff. Austria
// vie->tyr supported beats Germany tyr->vie head-on; vie is empty but not contested.
func TestBouncesSkipALosingHeadOnAttacker(t *testing.T) {
	id, _ := crafted(t, func(save map[string]any) {
		save["human"] = "Italy"
		save["units"] = map[string]any{
			"vie": unit("Austria", "Army"),
			"tyr": unit("Germany", "Army"),
			"boh": unit("Russia", "Army"),
			"tri": unit("Italy", "Army"),
			"bud": unit("Turkey", "Army"),
			"ser": unit("France", "Army"),
		}
	})
	submit(t, id, "Austria", [][]string{{"vie", "Move", "tyr"}})
	submit(t, id, "Germany", [][]string{{"tyr", "Move", "vie"}})
	submit(t, id, "Russia", [][]string{{"boh", "Support", "vie", "tyr"}})
	submit(t, id, "Italy", [][]string{{"tri", "Hold"}})
	submit(t, id, "Turkey", [][]string{{"bud", "Move", "tri"}})
	submit(t, id, "France", [][]string{{"ser", "Support", "bud", "tri"}})
	rep := callObj(t, "Advance", id)["phases"].([]any)[0].(map[string]any)
	for _, b := range list(rep["bounces"]) {
		if m := b.(map[string]any); m["province"].(string) == "vie" {
			t.Fatalf("vie is listed as a standoff %v, but the loser of a head-on does not contest it", m)
		}
	}
	// The retreating Italian army may go to vie: the province is empty and not contested.
	if got := treeKeysAt(t, legalTree(t, id, "Italy"), "tri", "Move"); !hasString(got, "vie") {
		t.Fatalf("retreat to vie is not offered: %v", got)
	}
}

// The follower-move shape of DATC 6.E.1: ber->pru supported dislodges pru, and kie->ber
// follows into the vacated Berlin. Russia's pru->ber is dislodged with ErrBounce, but its
// attack does not contest ber: the unit that dislodged it came from ber itself. If it did
// contest, the unsupported kie->ber could not have succeeded. No standoff entry for ber.
func TestBouncesSkipAFollowerMoveBehindTheHeadOnWinner(t *testing.T) {
	id, _ := crafted(t, func(save map[string]any) {
		save["human"] = "Russia"
		save["units"] = map[string]any{
			"ber": unit("Germany", "Army"),
			"kie": unit("Germany", "Army"),
			"sil": unit("Germany", "Army"),
			"pru": unit("Russia", "Army"),
		}
	})
	submit(t, id, "Germany", [][]string{{"ber", "Move", "pru"}, {"kie", "Move", "ber"}, {"sil", "Support", "ber", "pru"}})
	submit(t, id, "Russia", [][]string{{"pru", "Move", "ber"}})
	rep := callObj(t, "Advance", id)["phases"].([]any)[0].(map[string]any)
	results := map[string]string{}
	for _, o := range list(rep["orders"]) {
		m := o.(map[string]any)
		results[m["order"].([]any)[0].(string)+m["order"].([]any)[1].(string)] = m["result"].(string)
	}
	if results["berMove"] != "success" || results["kieMove"] != "success" {
		t.Fatalf("setup broken: ber %s kie %s", results["berMove"], results["kieMove"])
	}
	for _, b := range list(rep["bounces"]) {
		if m := b.(map[string]any); m["province"].(string) == "ber" {
			t.Fatalf("ber is listed as a standoff %v, but the dislodged pru attack does not contest it (6.E.1)", m)
		}
	}
}
