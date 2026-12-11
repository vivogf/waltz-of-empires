package variants

import "flag"

// The fixture command `go test ./... -run TestExportFixtures -update` passes -update to every
// test binary; without this declaration this package would fail with "flag provided but not
// defined". The flag has no effect here.
var _ = flag.Bool("update", false, "used only by package core tests")
