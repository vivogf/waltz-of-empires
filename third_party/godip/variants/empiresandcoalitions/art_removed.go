// This file replaces godip's generated bindata.go, which embedded the variant's SVG art.
// The vendored copy ships no art (see third_party/godip/PATCHES.md), so every SVGMap,
// SVGUnits and SVGFlags func that reads an asset returns this error.

package empiresandcoalitions

import "errors"

// Asset always fails: the embedded art was removed from this vendored copy.
func Asset(name string) ([]byte, error) {
	return nil, errors.New("art removed")
}
