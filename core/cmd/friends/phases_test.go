package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
	"time"

	"greatpowers/core/internal/game"
)

func TestDeadlineRetainsSeat(t *testing.T) {
	x := newTable(t)
	path := x.start(t)
	x.snap(t, x.a, path+"/orders", french)
	x.now = x.now.Add(10 * time.Second)
	x.restart(t)
	x.request(t, x.b, path+"/orders", german, 409)
	v := x.snap(t, x.b, path, "")
	if v.Step != 2 || v.State.Human != "Germany" || v.Ready || v.OpponentReady || v.Last == nil || v.State.Phase.Season != "Fall" {
		t.Fatal("deadline did not advance exactly once")
	}
	holds := 0
	for _, o := range v.Last.Phases[0].Orders {
		if o.Nation == "Germany" && o.Order[1] == "Hold" {
			holds++
		}
	}
	if holds != 3 {
		t.Fatalf("Germany held %d of 3 units", holds)
	}
	submitted := x.snap(t, x.b, path+"/orders", `{"step":2,"orders":[]}`)
	if !submitted.Ready || submitted.Step != 2 {
		t.Fatal("player did not regain control")
	}
	x.restart(t)
	if !x.snap(t, x.b, path, "").Ready {
		t.Fatal("empty accepted set not restored")
	}
	x.now = x.now.Add(time.Second * 10)
	if err := x.s.tick(); err != nil {
		t.Fatal(err)
	}
	if x.s.rooms[filepath.Base(path)].Step != 3 {
		t.Fatal("offline deadline did not resolve")
	}
}

// Use the core's positions, replacing the original solo seat with two online
// players. The setup is deliberately not available through any HTTP route.
func (x *table) position(t *testing.T, path, name string, edit func(*game.SaveFile)) {
	t.Helper()
	data, err := os.ReadFile(filepath.Join("..", "..", "testdata", "scenarios", name+".json"))
	if err != nil {
		t.Fatal(err)
	}
	r := x.s.rooms[filepath.Base(path)]
	var f game.SaveFile
	if err = json.Unmarshal(data, &f); err != nil {
		t.Fatal(err)
	}
	f.Human = ""
	edit(&f)
	r.Save = f
	if err = x.s.commit(r); err != nil {
		t.Fatal(err)
	}
	x.restart(t)
}

func TestRetreatAndMissedRetreat(t *testing.T) {
	for _, missed := range []bool{false, true} {
		x := newTable(t)
		path := x.start(t)
		x.position(t, path, "f-retreat", func(f *game.SaveFile) {
			f.Dislodgeds["hol"] = game.SaveUnit{Nation: "France", Type: "Army"}
		})
		v := x.snap(t, x.a, path, "")
		if v.State.Phase.Type != "Retreat" || v.Ready || !v.OpponentReady {
			t.Fatal("only France should need a retreat")
		}
		x.request(t, x.b, path+"/orders", `{"step":1,"orders":[]}`, 409)
		if missed {
			x.now = x.now.Add(time.Second * 10)
			v = x.snap(t, x.a, path, "")
			if v.Last == nil || len(v.Last.Phases[0].Disbanded) != 1 || v.Last.Phases[0].Disbanded[0].Province != "hol" {
				t.Fatal("missed retreat did not disband")
			}
		} else {
			v = x.snap(t, x.a, path+"/orders", `{"step":1,"orders":[["hol","Move","bel"]]}`)
			if v.Last == nil || len(v.Last.Phases[0].Retreats) != 1 || v.Last.Phases[0].Retreats[0].To != "bel" {
				t.Fatal("retreat to Belgium failed")
			}
		}
		if v.Step != 2 || v.State.Phase.Type == "Retreat" {
			t.Fatal("still waiting for irrelevant player")
		}
	}
}

func TestWinterBuildAndDisband(t *testing.T) {
	x := newTable(t)
	path := x.start(t)
	x.position(t, path, "f-build", func(f *game.SaveFile) {
		delete(f.Units, "par")
		delete(f.SupplyCenters, "mun")
	})
	v := x.snap(t, x.b, path, "")
	if v.Legal.MustDisband != 1 || v.Legal.Phase.Type != "Adjustment" {
		t.Fatal("Germany must disband")
	}
	x.snap(t, x.a, path+"/orders", `{"step":1,"orders":[["par","Build","Army"]]}`)
	x.restart(t)
	v = x.snap(t, x.b, path+"/orders", `{"step":1,"orders":[["mun","Disband"]]}`)
	if v.Step != 2 || v.Last == nil || v.State.Phase.Year != 1902 || v.State.Phase.Type != "Movement" {
		t.Fatal("expected spring movement")
	}
	built, removed := false, false
	for _, u := range v.Last.Phases[0].Built {
		if u.Nation == "France" && u.Province == "par" {
			built = true
		}
	}
	for _, u := range v.Last.Phases[0].Disbanded {
		if u.Nation == "Germany" && u.Province == "mun" {
			removed = true
		}
	}
	if !built || !removed {
		t.Fatal("missing build or disband")
	}
}

func TestBotsPlayAloneUntilHumanDecision(t *testing.T) {
	x := newTable(t)
	path := x.start(t)
	x.position(t, path, "f-retreat", func(f *game.SaveFile) {
		f.Dislodgeds["hol"] = game.SaveUnit{Nation: "France", Type: "Army"}
	})
	v := x.snap(t, x.a, path+"/orders", `{"step":1,"orders":[["hol","Disband"]]}`)
	// Four German units and four centres after Holland. Only England
	// (two units and three centres) can order builds.
	if v.State.Phase.Type != "Movement" || v.State.Phase.Year != 1902 || v.Last == nil || len(v.Last.Phases) != 2 {
		t.Fatal("expected automatic winter before spring")
	}
	winter := v.Last.Phases[1]
	if winter.Phase.Type != "Adjustment" || len(winter.Built) != 1 || winter.Built[0].Nation != "England" {
		t.Fatalf("expected an English bot build, got %v", winter.Built)
	}
}

func TestYearLimitEndsGame(t *testing.T) {
	x := newTable(t)
	path := x.start(t)
	x.position(t, path, "f-cap", func(f *game.SaveFile) {})
	x.snap(t, x.a, path+"/orders", `{"step":1,"orders":[]}`)
	v := x.snap(t, x.b, path+"/orders", `{"step":1,"orders":[]}`)
	if v.Status != "finished" || !v.State.Draw || v.Deadline != 0 || v.Last == nil {
		t.Fatal("expected year limit draw")
	}
	x.now = x.now.Add(24 * time.Hour)
	x.restart(t)
	if v2 := x.snap(t, x.b, path, ""); v2.Step != v.Step || v2.Status != "finished" {
		t.Fatal("finished game moved")
	}
	x.request(t, x.a, path+"/orders", `{"step":2,"orders":[]}`, 409)
}
