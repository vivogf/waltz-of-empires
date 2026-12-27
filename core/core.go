// Package core is the product engine behind the app. Every exported function takes and
// returns JSON strings, so the same contract can be bound by gomobile and later served by
// another engine. Errors read "<code>: <detail>"; a recovered panic reads "internal: ...".
package core

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"strings"
	"sync"

	"greatpowers/core/internal/game"
	"greatpowers/core/variants"
)

const (
	coreVersion  = "0.1.0"
	godipVersion = "cd24442"
	// saveFormat is defined once, in the game package that writes and migrates saves.
	saveFormat = game.SaveFormat
)

// mu guards the game store: godip states are not goroutine-safe.
var (
	mu     sync.Mutex
	games  = map[string]*game.Game{}
	nextID = 1
)

// call runs f under the store mutex and turns a panic into an "internal:" error, so a
// panic never crosses the gomobile boundary.
func call(f func() (any, error)) (out string, err error) {
	defer func() {
		if r := recover(); r != nil {
			out, err = "", game.Errorf(game.CodeInternal, "%v", r)
		}
	}()
	mu.Lock()
	defer mu.Unlock()
	v, err := f()
	if err != nil {
		return "", err
	}
	return game.Canonical(v)
}

// decode parses a JSON object input strictly enough to reject non-objects and trailing data.
// Only whitespace may follow the object: dec.More() alone would miss a stray "}" or "]".
func decode(input string, dst any) error {
	trimmed := strings.TrimSpace(input)
	if trimmed == "" || trimmed[0] != '{' {
		return game.Errorf(game.CodeBadJSON, "expected a JSON object")
	}
	dec := json.NewDecoder(bytes.NewReader([]byte(trimmed)))
	if err := dec.Decode(dst); err != nil {
		return game.Errorf(game.CodeBadJSON, "%v", err)
	}
	if _, err := dec.Token(); err != io.EOF {
		return game.Errorf(game.CodeBadJSON, "trailing data after JSON object")
	}
	return nil
}

func nextGameID() string {
	return fmt.Sprintf("g%d", nextID)
}

func lookupGame(id string) (*game.Game, error) {
	g, ok := games[id]
	if !ok {
		return nil, game.Errorf(game.CodeUnknownGame, "%s", id)
	}
	return g, nil
}

func lookupVariant(id string) (*variants.Entry, error) {
	e, ok := variants.Get(id)
	if !ok {
		return nil, game.Errorf(game.CodeUnknownVariant, "%s", id)
	}
	return e, nil
}

// Version returns {"core","godip","saveFormat"}.
func Version() (string, error) {
	return call(func() (any, error) {
		return map[string]any{"core": coreVersion, "godip": godipVersion, "saveFormat": saveFormat}, nil
	})
}

type variantView struct {
	StartControl map[string]string `json:"startControl"`
	ID           string            `json:"id"`
	Name         string            `json:"name"`
	NameRu       string            `json:"nameRu"`
	Nations      []string          `json:"nations"`
	SoloSCs      int               `json:"soloSCs"`
	TotalSCs     int               `json:"totalSCs"`
	Provinces    int               `json:"provinces"`
	ModeOf       string            `json:"modeOf,omitempty"`
	Rules        string            `json:"rules"`
	RulesRu      string            `json:"rulesRu"`
	CreatedBy    string            `json:"createdBy"`
	AdaptedBy    string            `json:"adaptedBy"`
	Attribution  string            `json:"attribution"`
	StartPhase   game.PhaseView    `json:"startPhase"`
	LastYear     int               `json:"lastYear"`
	InPicker     bool              `json:"inPicker"`
}

// Variants lists every registered map in menu order.
func Variants() (string, error) {
	return call(func() (any, error) {
		list := []variantView{}
		for _, e := range variants.All() {
			s, err := game.StartState(e)
			if err != nil {
				return nil, err
			}
			g := e.Variant.Graph()
			control := e.HomeTerritory
			if control == nil {
				control = game.DefaultHomeTerritory(g)
			}
			v := variantView{
				StartControl: game.ControlView(g, control, s),
				ID:           e.ID,
				Name:         e.Name,
				NameRu:       e.NameRu,
				SoloSCs:      e.Variant.SoloSCCount(s),
				TotalSCs:     len(g.AllSCs()),
				Provinces:    len(game.BaseProvinces(g)),
				ModeOf:       e.ModeOf,
				Rules:        e.Rules,
				RulesRu:      e.RulesRu,
				CreatedBy:    e.CreatedBy,
				AdaptedBy:    e.AdaptedBy,
				Attribution:  e.Attribution,
				StartPhase:   game.PhaseOf(s.Phase()),
				LastYear:     e.EffectiveLastYear(s.Phase().Year()),
				InPicker:     e.InPicker,
			}
			for _, n := range e.SortedNations() {
				v.Nations = append(v.Nations, string(n))
			}
			list = append(list, v)
		}
		return map[string]any{"variants": list}, nil
	})
}

// NewGame starts a game from {"variant","seed","human","botLevel","botLevels"} and returns
// {"gameId","state"}.
func NewGame(cfg string) (string, error) {
	return call(func() (any, error) {
		var c game.Config
		if err := decode(cfg, &c); err != nil {
			return nil, err
		}
		if c.Variant == "" {
			return nil, game.Errorf(game.CodeBadConfig, "missing variant")
		}
		e, err := lookupVariant(c.Variant)
		if err != nil {
			return nil, err
		}
		id := nextGameID()
		g, err := game.New(id, e, c)
		if err != nil {
			return nil, err
		}
		nextID++
		games[id] = g
		return map[string]any{"gameId": id, "state": g.View()}, nil
	})
}

// State returns the current State of a game.
func State(gameID string) (string, error) {
	return call(func() (any, error) {
		g, err := lookupGame(gameID)
		if err != nil {
			return nil, err
		}
		return g.View(), nil
	})
}

// DeleteGame drops a game from the store and returns {}.
func DeleteGame(gameID string) (string, error) {
	return call(func() (any, error) {
		if _, err := lookupGame(gameID); err != nil {
			return nil, err
		}
		delete(games, gameID)
		return map[string]any{}, nil
	})
}

// GraphJSON describes a variant's graph: nodes, directed edges with flags, SCs, home SCs and
// start units.
func GraphJSON(variant string) (string, error) {
	return call(func() (any, error) {
		e, err := lookupVariant(variant)
		if err != nil {
			return nil, err
		}
		return game.BuildGraph(e)
	})
}
