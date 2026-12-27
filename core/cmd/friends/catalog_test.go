package main

import (
	"bytes"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/zond/godip"

	"greatpowers/core/internal/game"
	"greatpowers/core/variants"
)

func TestOfflinePickerMapsCannotCreateHostedRooms(t *testing.T) {
	x := newHostedTable(t)
	for _, tc := range []struct{ variant, nation string }{
		{"veyrnel", "Seymora"},
		{"sengoku8", "Asakura"},
	} {
		fetchChat[map[string]any](t, x, x.a, "/games", hostedCreateInput(newRequestID(), tc.variant, tc.nation, 1), 400)
	}
}

func TestOfflinePickerRoomsCannotBeRestoredFromDisk(t *testing.T) {
	for _, tc := range []struct{ variant, nation string }{
		{"veyrnel", "Seymora"},
		{"sengoku8", "Asakura"},
	} {
		t.Run(tc.variant, func(t *testing.T) {
			dir := filepath.Join(t.TempDir(), "rooms")
			if err := os.Mkdir(dir, 0700); err != nil {
				t.Fatal(err)
			}
			entry, ok := variants.Get(tc.variant)
			if !ok {
				t.Fatal("missing map")
			}
			r, err := newRoom(fingerprint{1}, newRequestID(), time.Now().UnixMilli(), time.Minute, time.Hour,
				&expandConfig{variant: entry, nation: godip.Nation(tc.nation), minutes: 1})
			if err != nil {
				t.Fatal(err)
			}
			if _, err := game.FromSave(r.ID, entry, r.Save); err != nil {
				t.Fatalf("test room has an invalid position: %v", err)
			}
			data, err := json.Marshal(r)
			if err != nil {
				t.Fatal(err)
			}
			path := filepath.Join(dir, r.ID+".json")
			if err := os.WriteFile(path, data, 0600); err != nil {
				t.Fatal(err)
			}
			if _, err := openRoomStore(dir, time.Minute, time.Hour, true); err == nil || err.Error() != "invalid room file" {
				t.Fatalf("saved offline room accepted: %v", err)
			}
			if actual, err := os.ReadFile(path); err != nil || !bytes.Equal(actual, data) {
				t.Fatalf("saved room changed when reopening was refused: %v", err)
			}
		})
	}
}

func TestPrivatePreviewCannotCreateHostedRoom(t *testing.T) {
	x := newHostedTable(t)
	fetchChat[map[string]any](t, x, x.a, "/games", hostedCreateInput(newRequestID(), "middleearth", "Gondor", 1), 400)
}
