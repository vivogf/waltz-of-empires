package core

import (
	"encoding/json"

	"github.com/zond/godip"

	"greatpowers/core/internal/game"
)

func lookupNation(g *game.Game, nation string) (godip.Nation, error) {
	n := godip.Nation(nation)
	if !g.Entry.HasNation(n) {
		return "", game.Errorf(game.CodeUnknownNation, "%s", nation)
	}
	return n, nil
}

// LegalOrders returns the nation's OrderTree for the current phase:
// {"nation","phase","maxOrders","mustDisband","tree"}. Every root-to-leaf path of tree is one
// legal order token list.
func LegalOrders(gameID, nation string) (string, error) {
	return call(func() (any, error) {
		g, err := lookupGame(gameID)
		if err != nil {
			return nil, err
		}
		n, err := lookupNation(g, nation)
		if err != nil {
			return nil, err
		}
		return g.LegalTree(n), nil
	})
}

// Submit replaces the nation's pending orders for the current phase with the accepted
// orders of {"orders":[["lon","Move","nth"],…]} and returns {"results":[…],"accepted":N}.
func Submit(gameID, nation, orders string) (string, error) {
	return call(func() (any, error) {
		g, err := lookupGame(gameID)
		if err != nil {
			return nil, err
		}
		n, err := lookupNation(g, nation)
		if err != nil {
			return nil, err
		}
		if g.Finished {
			return nil, game.Errorf(game.CodeFinished, "%s", gameID)
		}
		var in struct {
			Orders *[][]string `json:"orders"`
		}
		if err := decode(orders, &in); err != nil {
			return nil, err
		}
		if in.Orders == nil {
			return nil, game.Errorf(game.CodeBadJSON, "missing orders")
		}
		return g.Submit(n, *in.Orders), nil
	})
}

// Advance lets the bots order, resolves the current phase and every following phase that
// does not need the human, and returns {"phases":[PhaseReport…],"state":State}.
func Advance(gameID string) (string, error) {
	return call(func() (any, error) {
		g, err := lookupGame(gameID)
		if err != nil {
			return nil, err
		}
		return g.Advance()
	})
}

// Save returns the full save JSON of a game (format version 1).
func Save(gameID string) (string, error) {
	return call(func() (any, error) {
		g, err := lookupGame(gameID)
		if err != nil {
			return nil, err
		}
		return g.Save(), nil
	})
}

// Load restores a game from save JSON into a new gameId and returns {"gameId","state"}.
// A save of an older format version is migrated to the current one first.
func Load(saveJSON string) (string, error) {
	return call(func() (any, error) {
		var head struct {
			Version *json.RawMessage `json:"version"`
		}
		if err := decode(saveJSON, &head); err != nil {
			return nil, err
		}
		if head.Version == nil {
			return nil, game.Errorf(game.CodeSave, "missing version")
		}
		version, err := game.ParseSaveVersion(string(*head.Version), game.SaveFormat)
		if err != nil {
			return nil, err
		}
		current, err := game.MigrateSave([]byte(saveJSON), version)
		if err != nil {
			return nil, err
		}
		var f game.SaveFile
		if err := decode(string(current), &f); err != nil {
			return nil, err
		}
		if f.Variant == "" {
			return nil, game.Errorf(game.CodeSave, "missing variant")
		}
		e, err := lookupVariant(f.Variant)
		if err != nil {
			return nil, err
		}
		id := nextGameID()
		g, err := game.FromSave(id, e, f)
		if err != nil {
			return nil, err
		}
		nextID++
		games[id] = g
		return map[string]any{"gameId": id, "state": g.View()}, nil
	})
}

// Replay returns turn turn (-1: the last) of the game's history, rebuilt from the save's
// history alone: {"turn","turns","phases":[PhaseReport…],"before":State|null,"diverged"}. The
// phases are the reports the turn's Advance gave (botThinkMs empty), before the board it
// started on. diverged: the engine did not reproduce the recorded history up to this turn; its
// phases then carry only the recorded phase, orders and scChanges, and before is null. It
// never changes the game or its save.
func Replay(gameID string, turn int) (string, error) {
	return call(func() (any, error) {
		g, err := lookupGame(gameID)
		if err != nil {
			return nil, err
		}
		return g.Replay(turn)
	})
}
