package vdip

import (
	"bufio"
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
)

// The one pinned vDiplomacy source. Every generated package records this commit.
const (
	SourceRepo   = "https://github.com/Sleepcap/vDiplomacy"
	SourceCommit = "72c81f0dd73bedccc11f13a750dfcc62f580549a"
	// SourceLicense is the licence of the vDiplomacy code and map data.
	SourceLicense = "AGPL-3.0"
	// SourceLicenseSPDX is the exact SPDX id for the file headers: webDiplomacy's file headers
	// (e.g. variants/install.php) grant "version 3 of the License, or (at your option) any later version".
	SourceLicenseSPDX = "AGPL-3.0-or-later"
	rawBase           = "https://raw.githubusercontent.com/Sleepcap/vDiplomacy/" + SourceCommit + "/"
)

// RawURL returns the download URL of a repository file at the pinned commit.
func RawURL(path string) string { return rawBase + path }

// ManifestName is the file in the cache directory that lists every cached file with its SHA-256.
const ManifestName = "MANIFEST"

// Cache is a directory holding repository files at their repository paths plus a MANIFEST.
type Cache struct {
	Dir string
	// sums maps a repository path to its expected SHA-256 (hex), from MANIFEST.
	sums map[string]string
}

// OpenCache reads the cache manifest. A missing manifest gives an empty cache.
func OpenCache(dir string) (*Cache, error) {
	c := &Cache{Dir: dir, sums: map[string]string{}}
	data, err := os.ReadFile(filepath.Join(dir, ManifestName))
	if os.IsNotExist(err) {
		return c, nil
	}
	if err != nil {
		return nil, err
	}
	sc := bufio.NewScanner(bytes.NewReader(data))
	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		f := strings.Fields(line)
		if len(f) != 2 || len(f[0]) != 64 {
			return nil, fmt.Errorf("%s: bad line %q", ManifestName, line)
		}
		c.sums[f[1]] = f[0]
	}
	if commit := manifestCommit(data); commit != SourceCommit {
		return nil, fmt.Errorf("%s: cache is for commit %q, converter is pinned to %s", ManifestName, commit, SourceCommit)
	}
	return c, sc.Err()
}

func manifestCommit(data []byte) string {
	for _, line := range strings.Split(string(data), "\n") {
		if rest, ok := strings.CutPrefix(line, "# commit "); ok {
			return strings.TrimSpace(rest)
		}
	}
	return ""
}

// Read returns a cached file after checking its SHA-256 against the manifest.
func (c *Cache) Read(path string) ([]byte, error) {
	want, ok := c.sums[path]
	if !ok {
		return nil, fmt.Errorf("vdip: %s is not in the cache %s (run vdipconv -fetch)", path, c.Dir)
	}
	data, err := os.ReadFile(filepath.Join(c.Dir, filepath.FromSlash(path)))
	if err != nil {
		return nil, err
	}
	if got := sha256Hex(data); got != want {
		return nil, fmt.Errorf("vdip: %s: sha256 %s, manifest says %s", path, got, want)
	}
	return data, nil
}

// Has reports whether the cache lists path.
func (c *Cache) Has(path string) bool { _, ok := c.sums[path]; return ok }

// Paths returns every cached path, sorted.
func (c *Cache) Paths() []string {
	var ps []string
	for p := range c.sums {
		ps = append(ps, p)
	}
	sort.Strings(ps)
	return ps
}

// Fetch downloads path at the pinned commit into the cache (only if it is not cached yet).
func (c *Cache) Fetch(client *http.Client, path string) error {
	if c.Has(path) {
		return nil
	}
	resp, err := client.Get(RawURL(path))
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("vdip: GET %s: %s", RawURL(path), resp.Status)
	}
	data, err := io.ReadAll(resp.Body)
	if err != nil {
		return err
	}
	dst := filepath.Join(c.Dir, filepath.FromSlash(path))
	if err := os.MkdirAll(filepath.Dir(dst), 0o755); err != nil {
		return err
	}
	if err := os.WriteFile(dst, data, 0o644); err != nil {
		return err
	}
	c.sums[path] = sha256Hex(data)
	return nil
}

// WriteManifest writes MANIFEST with the pinned commit and every file's SHA-256, sorted by path.
func (c *Cache) WriteManifest() error {
	var b strings.Builder
	b.WriteString("# vDiplomacy files cached by core/cmd/vdipconv (licence " + SourceLicense + ", see LICENSE)\n")
	b.WriteString("# repo " + SourceRepo + "\n")
	b.WriteString("# commit " + SourceCommit + "\n")
	for _, p := range c.Paths() {
		fmt.Fprintf(&b, "%s  %s\n", c.sums[p], p)
	}
	return os.WriteFile(filepath.Join(c.Dir, ManifestName), []byte(b.String()), 0o644)
}

func sha256Hex(data []byte) string {
	s := sha256.Sum256(data)
	return hex.EncodeToString(s[:])
}

// FetchMap downloads the files ParseMap needs for one variant folder: variant.php,
// install.php and classes/<name>.php of every overridden class except drawMap.
func (c *Cache) FetchMap(client *http.Client, folder string) error {
	for _, f := range []string{"variant.php", "install.php"} {
		if err := c.Fetch(client, FolderPath(folder, f)); err != nil {
			return err
		}
	}
	vsrc, err := c.Read(FolderPath(folder, "variant.php"))
	if err != nil {
		return err
	}
	pf, err := parsePHP(string(vsrc))
	if err != nil {
		return err
	}
	for _, kv := range pf.thisIndexed("variantClasses") {
		if kv[0] == "drawMap" {
			continue
		}
		if err := c.Fetch(client, FolderPath(folder, "classes/"+kv[0]+".php")); err != nil {
			return err
		}
	}
	return nil
}
