// Command botgame plays a game between bots and writes chosen seasons of its history as a test
// fixture: the start state, the legal orders of one nation at the start, and for each kept season
// the board it started on and the phase reports of its turns, merged into one turn as a game
// shows it when the player has nothing to do in between. Used for
// android/shared/src/jvmTest/resources/results/am-bot-game.json:
//
//	go run ./cmd/botgame -variant ancientmediterranean -seed 7 -bots hard -advances 24 \
//	    -nation Rome -keep "Fall,Spring 6" ../android/shared/src/jvmTest/resources/results/am-bot-game.json
package main

import (
	"encoding/json"
	"flag"
	"fmt"
	"os"
	"strings"

	core "greatpowers/core"
)

type phaseKey struct {
	Phase struct {
		Season string `json:"season"`
		Year   int    `json:"year"`
	} `json:"phase"`
}

type season struct {
	Name   string            `json:"name"`
	Before json.RawMessage   `json:"before"`
	Phases []json.RawMessage `json:"phases"`
}

func must(s string, err error) json.RawMessage {
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
	return json.RawMessage(s)
}

func main() {
	variant := flag.String("variant", "ancientmediterranean", "variant id")
	seed := flag.Int("seed", 7, "game seed")
	bots := flag.String("bots", "hard", "bot level of every nation")
	advances := flag.Int("advances", 24, "Advance calls to play")
	nation := flag.String("nation", "Rome", "nation whose legal orders at the start are written")
	keep := flag.String("keep", "Fall", `seasons to write: "Fall" keeps every Fall, "Spring 6" one season`)
	flag.Parse()
	if flag.NArg() != 1 {
		fmt.Fprintln(os.Stderr, "usage: botgame [flags] <out.json>")
		os.Exit(2)
	}
	cfg := fmt.Sprintf(`{"variant":%q,"seed":%d,"human":"","botLevel":%q}`, *variant, *seed, *bots)
	var started struct {
		GameID string `json:"gameId"`
	}
	if err := json.Unmarshal(must(core.NewGame(cfg)), &started); err != nil {
		panic(err)
	}
	id := started.GameID
	doc := struct {
		Config  string                     `json:"config"`
		Initial json.RawMessage            `json:"initial"`
		Legal   map[string]json.RawMessage `json:"legal"`
		Seasons []season                   `json:"seasons"`
	}{Config: cfg, Initial: must(core.State(id)), Legal: map[string]json.RawMessage{*nation: must(core.LegalOrders(id, *nation))}}

	var all []season
	for i := 0; i < *advances; i++ {
		must(core.Advance(id))
		var turn struct {
			Phases []json.RawMessage `json:"phases"`
			Before json.RawMessage   `json:"before"`
		}
		if err := json.Unmarshal(must(core.Replay(id, -1)), &turn); err != nil {
			panic(err)
		}
		for _, p := range turn.Phases {
			var k phaseKey
			if err := json.Unmarshal(p, &k); err != nil {
				panic(err)
			}
			name := fmt.Sprintf("%s %d", k.Phase.Season, k.Phase.Year)
			if len(all) == 0 || all[len(all)-1].Name != name {
				all = append(all, season{Name: name, Before: turn.Before})
			}
			all[len(all)-1].Phases = append(all[len(all)-1].Phases, p)
		}
	}
	wanted := strings.Split(*keep, ",")
	for _, s := range all {
		for _, w := range wanted {
			w = strings.TrimSpace(w)
			if s.Name == w || strings.HasPrefix(s.Name, w+" ") {
				doc.Seasons = append(doc.Seasons, s)
				break
			}
		}
	}
	b, err := json.Marshal(doc)
	if err != nil {
		panic(err)
	}
	if err := os.WriteFile(flag.Arg(0), append(b, '\n'), 0o644); err != nil {
		panic(err)
	}
	names := make([]string, len(doc.Seasons))
	for i, s := range doc.Seasons {
		names[i] = s.Name
	}
	fmt.Printf("%d bytes, seasons: %s\n", len(b), strings.Join(names, ", "))
}
