// Command vdipconv converts vDiplomacy map definitions (install.php and friends, AGPL-3.0-or-later) at
// one pinned commit into godip variant packages under core/variants/gen/<id>/.
//
// Run from core/:
//
//	go run ./cmd/vdipconv            # convert every converted map from the committed cache
//	go run ./cmd/vdipconv wwii       # convert one map
//	go run ./cmd/vdipconv -fetch     # download missing files at the pinned commit first
//
// The cache (default cmd/vdipconv/testdata/vdiplomacy) holds the files at their repository
// paths plus a MANIFEST with their SHA-256; conversion reads only the cache, so it never needs
// the network unless -fetch is given.
package main

import (
	"flag"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"time"

	"greatpowers/core/cmd/vdipconv/vdip"
)

func main() {
	if err := run(os.Args[1:]); err != nil {
		fmt.Fprintln(os.Stderr, "vdipconv:", err)
		os.Exit(1)
	}
}

func run(args []string) error {
	fs := flag.NewFlagSet("vdipconv", flag.ContinueOnError)
	cacheDir := fs.String("cache", filepath.Join("cmd", "vdipconv", "testdata", "vdiplomacy"), "cache directory")
	outDir := fs.String("out", filepath.Join("variants", "gen"), "output directory for generated packages")
	fetch := fs.Bool("fetch", false, "download missing source files at the pinned commit into the cache")
	if err := fs.Parse(args); err != nil {
		return err
	}
	cache, err := vdip.OpenCache(*cacheDir)
	if err != nil {
		return err
	}
	if *fetch {
		client := &http.Client{Timeout: time.Minute}
		if err := cache.Fetch(client, "LICENSE"); err != nil {
			return err
		}
		for _, s := range vdip.Specs {
			if err := cache.FetchMap(client, s.Folder); err != nil {
				return err
			}
		}
		if err := cache.WriteManifest(); err != nil {
			return err
		}
		fmt.Printf("cache %s: %d files at %s\n", *cacheDir, len(cache.Paths()), vdip.SourceCommit)
	}
	ids := fs.Args()
	if len(ids) == 0 {
		for _, s := range vdip.Specs {
			if s.Generate {
				ids = append(ids, s.ID)
			}
		}
	}
	for _, id := range ids {
		spec, ok := vdip.SpecByID(id)
		if !ok || !spec.Generate {
			return fmt.Errorf("unknown converted map %q", id)
		}
		files, err := vdip.Convert(spec, cache.Read)
		if err != nil {
			return err
		}
		dir := filepath.Join(*outDir, spec.ID)
		if err := os.RemoveAll(dir); err != nil {
			return err
		}
		if err := os.MkdirAll(dir, 0o755); err != nil {
			return err
		}
		for _, f := range files {
			if err := os.WriteFile(filepath.Join(dir, f.Name), f.Data, 0o644); err != nil {
				return err
			}
		}
		fmt.Printf("%s: %s → %s (%d files)\n", spec.ID, vdip.FolderPath(spec.Folder, "install.php"), dir, len(files))
	}
	return nil
}
