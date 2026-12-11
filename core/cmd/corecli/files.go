package main

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"

	"greatpowers/core"
)

func loadFile(path string) (string, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return "", err
	}
	out, err := core.Load(string(raw))
	if err != nil {
		return "", err
	}
	var res struct {
		GameID string `json:"gameId"`
	}
	if err := json.Unmarshal([]byte(out), &res); err != nil {
		return "", err
	}
	return res.GameID, nil
}

// writeSave writes Save(id) atomically (temp file + rename).
func writeSave(id, path string) (string, error) {
	s, err := core.Save(id)
	if err != nil {
		return "", err
	}
	tmp, err := os.CreateTemp(filepath.Dir(path), ".corecli-save-*")
	if err != nil {
		return "", err
	}
	if _, err := tmp.WriteString(s + "\n"); err != nil {
		tmp.Close()
		os.Remove(tmp.Name())
		return "", err
	}
	if err := tmp.Close(); err != nil {
		os.Remove(tmp.Name())
		return "", err
	}
	return s, os.Rename(tmp.Name(), path)
}

// onFile loads the save, runs f on the game, writes the save back and returns f's output.
func onFile(path string, f func(id string) (string, error)) (string, error) {
	id, err := loadFile(path)
	if err != nil {
		return "", err
	}
	out, err := f(id)
	if err != nil {
		return "", err
	}
	if _, err := writeSave(id, path); err != nil {
		return "", err
	}
	return out, nil
}

func saveNew(cfg, path string) (string, error) {
	out, err := core.NewGame(cfg)
	if err != nil {
		return "", err
	}
	var res struct {
		GameID string `json:"gameId"`
	}
	if err := json.Unmarshal([]byte(out), &res); err != nil {
		return "", fmt.Errorf("NewGame output: %w", err)
	}
	return writeSave(res.GameID, path)
}
