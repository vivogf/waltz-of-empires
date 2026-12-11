package core_test

import (
	"encoding/json"
	"strings"
	"testing"

	"greatpowers/core"
)

// TestReplayContract: Replay(-1) right after an Advance gives back that Advance's reports
// (botThinkMs empty) and the state it started from; Replay of an unknown game or turn fails
// with a coded error.
func TestReplayContract(t *testing.T) {
	id, _ := newGame(t, gameCfg(3, "France"))
	var lastAdv map[string]any
	var lastBefore any
	for i := 0; i < 4; i++ {
		lastBefore = callObj(t, "State", id)
		lastAdv = callObj(t, "Advance", id)
	}
	raw, err := core.Replay(id, -1)
	if err != nil {
		t.Fatal(err)
	}
	var got map[string]any
	if err := json.Unmarshal([]byte(raw), &got); err != nil {
		t.Fatal(err)
	}
	if got["turn"].(float64) != 3 || got["turns"].(float64) != 4 || got["diverged"] != false {
		t.Fatalf("turn %v of %v, diverged %v", got["turn"], got["turns"], got["diverged"])
	}
	for _, p := range list(lastAdv["phases"]) {
		p.(map[string]any)["botThinkMs"] = map[string]any{}
	}
	if toJSON(t, got["phases"]) != toJSON(t, lastAdv["phases"]) {
		t.Fatal("replayed phases differ from the Advance")
	}
	if toJSON(t, got["before"]) != toJSON(t, lastBefore) {
		t.Fatal("replayed board differs from the State before the Advance")
	}
	for _, c := range []struct {
		id   string
		turn int
		code string
	}{{"nope", 0, "unknown_game:"}, {id, 4, "bad_config:"}} {
		if _, err := core.Replay(c.id, c.turn); err == nil || !strings.HasPrefix(err.Error(), c.code) {
			t.Fatalf("Replay(%s, %d): %v", c.id, c.turn, err)
		}
	}
}

// replayTurn is core.Replay(id, turn) decoded.
func replayTurn(t *testing.T, id string, turn int) map[string]any {
	t.Helper()
	raw, err := core.Replay(id, turn)
	if err != nil {
		t.Fatalf("Replay(%s, %d): %v", id, turn, err)
	}
	return obj(t, raw)
}

// boardOf is a State as Replay's "before" gives it: no game id, no pending orders.
func boardOf(st map[string]any) map[string]any {
	delete(st, "gameId")
	st["pendingOrders"] = map[string]any{}
	return st
}

// TestReplaySaveFixturesMatchAdvance: every v1 fixture, loaded, replays into exactly the turns
// its recipe's uninterrupted play showed (every report field, botThinkMs aside, and the board
// before each turn), and a later Advance of the loaded game extends the replay.
func TestReplaySaveFixturesMatchAdvance(t *testing.T) {
	for _, r := range saveRecipes {
		t.Run(r.name, func(t *testing.T) {
			human := humanOf(t, r.cfg)
			id, st := newGame(t, r.cfg)
			var befores, phases []any
			for i := 0; !r.stop(st); i++ {
				if i == 300 || st["finished"].(bool) {
					t.Fatalf("no stop before %s", phaseStr(st["phase"]))
				}
				if human != "" {
					submit(t, id, human, humanPolicy(t, id, human))
				}
				befores = append(befores, boardOf(callObj(t, "State", id)))
				adv := callObj(t, "Advance", id)
				for _, p := range list(adv["phases"]) {
					p.(map[string]any)["botThinkMs"] = map[string]any{}
				}
				phases = append(phases, adv["phases"])
				st = adv["state"].(map[string]any)
			}
			loaded, _ := loadSave(t, readFixture(t, r.name))
			for i := range phases {
				got := replayTurn(t, loaded, i)
				if got["diverged"] != false || int(got["turns"].(float64)) != len(phases) {
					t.Fatalf("turn %d: diverged %v, %v turns, want %d", i, got["diverged"], got["turns"], len(phases))
				}
				if toJSON(t, got["phases"]) != toJSON(t, phases[i]) {
					t.Fatalf("turn %d: replayed reports differ from the Advance\nreplay %s\nlive   %s", i, toJSON(t, got["phases"]), toJSON(t, phases[i]))
				}
				if toJSON(t, boardOf(got["before"].(map[string]any))) != toJSON(t, befores[i]) {
					t.Fatalf("turn %d: replayed board differs from the State before the Advance", i)
				}
			}
			before := boardOf(callObj(t, "State", loaded))
			adv := callObj(t, "Advance", loaded)
			for _, p := range list(adv["phases"]) {
				p.(map[string]any)["botThinkMs"] = map[string]any{}
			}
			got := replayTurn(t, loaded, -1)
			if int(got["turns"].(float64)) != len(phases)+1 || toJSON(t, got["phases"]) != toJSON(t, adv["phases"]) ||
				toJSON(t, boardOf(got["before"].(map[string]any))) != toJSON(t, before) {
				t.Fatal("the turn after Load does not extend the replay like the Advance")
			}
		})
	}
}
