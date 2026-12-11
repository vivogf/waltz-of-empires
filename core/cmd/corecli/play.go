package main

import (
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"sort"
	"strings"

	"greatpowers/core"
)

type phaseJSON struct {
	Year   int    `json:"year"`
	Season string `json:"season"`
	Type   string `json:"type"`
}

type reportJSON struct {
	Phase     phaseJSON         `json:"phase"`
	Orders    []json.RawMessage `json:"orders"`
	Moves     []json.RawMessage `json:"moves"`
	Bounces   []json.RawMessage `json:"bounces"`
	Dislodged []json.RawMessage `json:"dislodged"`
	Retreats  []json.RawMessage `json:"retreats"`
	Disbanded []json.RawMessage `json:"disbanded"`
	Built     []json.RawMessage `json:"built"`
	SCChanges []json.RawMessage `json:"scChanges"`
}

type stateJSON struct {
	Phase    phaseJSON      `json:"phase"`
	SCCounts map[string]int `json:"scCounts"`
	Winner   string         `json:"winner"`
	Finished bool           `json:"finished"`
	Draw     bool           `json:"draw"`
}

func scLine(counts map[string]int) (string, int) {
	names := make([]string, 0, len(counts))
	for n := range counts {
		names = append(names, n)
	}
	sort.Strings(names)
	parts := make([]string, 0, len(names))
	total := 0
	for _, n := range names {
		parts = append(parts, fmt.Sprintf("%s=%d", n, counts[n]))
		total += counts[n]
	}
	return strings.Join(parts, " "), total
}

// play runs a bot-only game. The output has no timing values, so it is identical for the
// same seed.
func play(args []string) (string, error) {
	fs := flag.NewFlagSet("play", flag.ContinueOnError)
	fs.SetOutput(io.Discard)
	variant := fs.String("variant", "classical", "variant id")
	seed := fs.Int64("seed", 1, "game seed")
	until := fs.Int("until", 0, "stop after the last phase of this year (0 = play to the end)")
	level := fs.String("level", "", "bot level for every nation (default: core default)")
	levels := fs.String("levels", "", "same as --level")
	if err := fs.Parse(args); err != nil {
		return "", fmt.Errorf("play: %v\n%s", err, usage)
	}
	if fs.NArg() != 0 {
		return "", fmt.Errorf("play: unexpected arguments %v\n%s", fs.Args(), usage)
	}
	if *levels != "" {
		if *level != "" && *level != *levels {
			return "", fmt.Errorf("play: --level %q and --levels %q disagree\n%s", *level, *levels, usage)
		}
		*level = *levels
	}
	cfg := map[string]any{"variant": *variant, "seed": *seed, "human": ""}
	if *level != "" {
		cfg["botLevel"] = *level
	}
	rawCfg, _ := json.Marshal(cfg)
	out, err := core.NewGame(string(rawCfg))
	if err != nil {
		return "", err
	}
	var created struct {
		GameID string    `json:"gameId"`
		State  stateJSON `json:"state"`
	}
	if err := json.Unmarshal([]byte(out), &created); err != nil {
		return "", err
	}
	id, st := created.GameID, created.State
	var b strings.Builder
	fmt.Fprintf(&b, "play %s seed %d\n", *variant, *seed)
	for calls := 0; !st.Finished && (*until == 0 || st.Phase.Year <= *until); calls++ {
		if calls > 100000 {
			return "", fmt.Errorf("play: no end after %d Advance calls", calls)
		}
		out, err := core.Advance(id)
		if err != nil {
			return "", err
		}
		var adv struct {
			Phases []reportJSON `json:"phases"`
			State  stateJSON    `json:"state"`
		}
		if err := json.Unmarshal([]byte(out), &adv); err != nil {
			return "", err
		}
		st = adv.State
		_, total := scLine(st.SCCounts)
		for i, r := range adv.Phases {
			fmt.Fprintf(&b, "%d %s %s: orders=%d moves=%d bounces=%d dislodged=%d retreats=%d disbanded=%d built=%d scChanges=%d",
				r.Phase.Year, r.Phase.Season, r.Phase.Type, len(r.Orders), len(r.Moves), len(r.Bounces),
				len(r.Dislodged), len(r.Retreats), len(r.Disbanded), len(r.Built), len(r.SCChanges))
			if i == len(adv.Phases)-1 {
				// SC total of the State this Advance call returned (after its last phase).
				fmt.Fprintf(&b, " scTotal=%d", total)
			}
			b.WriteString("\n")
		}
	}
	line, total := scLine(st.SCCounts)
	fmt.Fprintf(&b, "final SCs: %s (total %d)\n", line, total)
	switch {
	case st.Winner != "":
		fmt.Fprintf(&b, "winner: %s", st.Winner)
	case st.Draw:
		b.WriteString("winner: none (draw at the year cap)")
	case st.Finished:
		b.WriteString("winner: none (game over)")
	default:
		fmt.Fprintf(&b, "winner: none (stopped at %s %d %s)", st.Phase.Season, st.Phase.Year, st.Phase.Type)
	}
	return b.String(), nil
}
