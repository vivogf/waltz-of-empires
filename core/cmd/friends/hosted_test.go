package main

import (
	"encoding/hex"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func hostedTestFP(n int) fingerprint {
	var fp fingerprint
	fp[0] = byte(n)
	fp[1] = byte(n >> 8)
	fp[31] = byte(n*31 + 7)
	return fp
}

func hostedTestHex(fp fingerprint) string {
	return hex.EncodeToString(fp[:])
}

func hostedTestRequest(remote string) *http.Request {
	return &http.Request{RemoteAddr: remote, Header: make(http.Header)}
}

func hostedTestAny(t *testing.T, behindProxy bool) *hostedAccess {
	t.Helper()
	h, err := newHostedAccess("any", "", behindProxy)
	if err != nil {
		t.Fatalf("newHostedAccess(any): %v", err)
	}
	return h
}

func hostedTestExpectStatus(t *testing.T, err error, status int) {
	t.Helper()
	if err == nil {
		t.Fatalf("expected error with status %d, got nil", status)
	}
	prob, ok := err.(problem)
	if !ok {
		t.Fatalf("expected problem error, got %T: %v", err, err)
	}
	if prob.status != status {
		t.Fatalf("expected status %d, got %d (%q)", status, prob.status, prob.code)
	}
}

func hostedTestExpectOK(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatalf("expected success, got %v", err)
	}
}

func hostedTestWriteOwners(t *testing.T, content string, perm os.FileMode) string {
	t.Helper()
	path := filepath.Join(t.TempDir(), "owners.txt")
	if err := os.WriteFile(path, []byte(content), 0o600); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(path, perm); err != nil {
		t.Fatal(err)
	}
	return path
}

func TestHostedNilCompatibility(t *testing.T) {
	var h *hostedAccess
	fp := hostedTestFP(1)
	if !h.canCreate(fp) {
		t.Fatal("nil hostedAccess must allow private mode")
	}
	hostedTestExpectOK(t, h.admitCreate(nil, fp, time.Time{}))
	hostedTestExpectOK(t, h.admitJoin(nil, fp, time.Time{}))
	hostedTestExpectOK(t, h.admitCreate(hostedTestRequest("bogus"), fp, time.Time{}))
}

func TestHostedConstructorModes(t *testing.T) {
	for _, mode := range []string{"", "private", "ANY", "Allowlist", "allow"} {
		if _, err := newHostedAccess(mode, "", false); err == nil {
			t.Fatalf("mode %q: expected error", mode)
		}
	}
	if _, err := newHostedAccess("any", "owners.txt", false); err == nil {
		t.Fatal("any with owners file: expected error")
	}
	if _, err := newHostedAccess("allowlist", "", false); err == nil {
		t.Fatal("allowlist without owners file: expected error")
	}
	if hostedTestAny(t, false).canCreate(hostedTestFP(99)) != true {
		t.Fatal("any mode must allow any player")
	}
}

func TestHostedAllowlistParsing(t *testing.T) {
	alice, bob, mallory := hostedTestFP(1), hostedTestFP(2), hostedTestFP(3)
	content := "\n" + hostedTestHex(alice) + "\n\n" + hostedTestHex(bob) + "\n" + hostedTestHex(alice)
	h, err := newHostedAccess("allowlist", hostedTestWriteOwners(t, content, 0o600), false)
	if err != nil {
		t.Fatalf("valid allowlist: %v", err)
	}
	if !h.canCreate(alice) || !h.canCreate(bob) {
		t.Fatal("listed owners must be allowed")
	}
	if h.canCreate(mallory) {
		t.Fatal("unlisted player must be denied")
	}

	empty, err := newHostedAccess("allowlist", hostedTestWriteOwners(t, "", 0o600), false)
	if err != nil {
		t.Fatalf("empty allowlist: %v", err)
	}
	if empty.canCreate(alice) {
		t.Fatal("empty allowlist must deny everyone")
	}

	noFinalNewline, err := newHostedAccess("allowlist", hostedTestWriteOwners(t, hostedTestHex(alice), 0o400), false)
	if err != nil {
		t.Fatalf("owner-only 0400 without final newline: %v", err)
	}
	if !noFinalNewline.canCreate(alice) {
		t.Fatal("listed owner must be allowed")
	}
}

func TestHostedAllowlistRejectsInvalidEntries(t *testing.T) {
	valid := hostedTestFP(1)
	cases := map[string]string{
		"uppercase":  strings.Repeat("A", 64),
		"short":      hostedTestHex(valid)[:63],
		"long":       hostedTestHex(valid) + "a",
		"nonhex":     strings.Repeat("g", 64),
		"leading":    " " + hostedTestHex(valid),
		"trailing":   hostedTestHex(valid) + " ",
		"crlf":       hostedTestHex(valid) + "\r",
		"prefixed":   "0x" + hostedTestHex(valid)[:62],
		"short line": "abc",
	}
	for name, entry := range cases {
		t.Run(name, func(t *testing.T) {
			path := hostedTestWriteOwners(t, entry+"\n", 0o600)
			if _, err := newHostedAccess("allowlist", path, false); err == nil {
				t.Fatalf("entry %q: expected error", entry)
			}
		})
	}
}

func TestHostedAllowlistRejectsInvalidFiles(t *testing.T) {
	valid := hostedTestFP(1)

	path := hostedTestWriteOwners(t, hostedTestHex(valid)+"\n", 0o644)
	if _, err := newHostedAccess("allowlist", path, false); err == nil {
		t.Fatal("group/other-readable owners file: expected error")
	}
	path = hostedTestWriteOwners(t, hostedTestHex(valid)+"\n", 0o640)
	if _, err := newHostedAccess("allowlist", path, false); err == nil {
		t.Fatal("group-readable owners file: expected error")
	}
	if _, err := newHostedAccess("allowlist", t.TempDir(), false); err == nil {
		t.Fatal("directory owners file: expected error")
	}
	if _, err := newHostedAccess("allowlist", filepath.Join(t.TempDir(), "missing"), false); err == nil {
		t.Fatal("missing owners file: expected error")
	}
	tooLarge := hostedTestWriteOwners(t, strings.Repeat("a", 64*1024+1), 0o600)
	if _, err := newHostedAccess("allowlist", tooLarge, false); err == nil {
		t.Fatal("oversized owners file: expected error")
	}
	exactLimit := hostedTestWriteOwners(t, strings.Repeat("\n", 64*1024), 0o600)
	if _, err := newHostedAccess("allowlist", exactLimit, false); err != nil {
		t.Fatalf("exactly 64 KiB owners file: %v", err)
	}
}

func TestHostedAllowlistErrorsDoNotLeakContent(t *testing.T) {
	valid := hostedTestFP(42)
	sentinel := strings.Repeat("z", 64)
	path := hostedTestWriteOwners(t, hostedTestHex(valid)+"\n"+sentinel+"\n", 0o600)
	_, err := newHostedAccess("allowlist", path, false)
	if err == nil {
		t.Fatal("expected error")
	}
	if strings.Contains(err.Error(), sentinel) || strings.Contains(err.Error(), hostedTestHex(valid)) {
		t.Fatalf("error leaked owners content: %q", err.Error())
	}
}

var hostedTestBase = time.Date(2031, 2, 3, 4, 0, 0, 0, time.UTC)

func hostedTestAddr(n int) string {
	return fmt.Sprintf("192.0.2.%d:443", n%250+1)
}

func TestHostedCreatePlayerCap(t *testing.T) {
	h := hostedTestAny(t, false)
	player := hostedTestFP(1)
	for i := 0; i < 4; i++ {
		hostedTestExpectOK(t, h.admitCreate(hostedTestRequest(hostedTestAddr(i+1)), player, hostedTestBase))
	}
	hostedTestExpectStatus(t, h.admitCreate(hostedTestRequest(hostedTestAddr(5)), player, hostedTestBase), 429)
}

func TestHostedCreateAddressCapWithFreshPlayers(t *testing.T) {
	h := hostedTestAny(t, false)
	for i := 0; i < 8; i++ {
		hostedTestExpectOK(t, h.admitCreate(hostedTestRequest("198.51.100.9:443"), hostedTestFP(100+i), hostedTestBase))
	}
	hostedTestExpectStatus(t, h.admitCreate(hostedTestRequest("198.51.100.9:443"), hostedTestFP(999), hostedTestBase), 429)
}

func TestHostedCreateGlobalCapWithFreshKeys(t *testing.T) {
	h := hostedTestAny(t, false)
	for i := 0; i < 24; i++ {
		hostedTestExpectOK(t, h.admitCreate(hostedTestRequest(hostedTestAddr(i+1)), hostedTestFP(1000+i), hostedTestBase))
	}
	hostedTestExpectStatus(t, h.admitCreate(hostedTestRequest(hostedTestAddr(200)), hostedTestFP(9999), hostedTestBase), 429)
}

func TestHostedJoinCaps(t *testing.T) {
	t.Run("player", func(t *testing.T) {
		h := hostedTestAny(t, false)
		player := hostedTestFP(1)
		for i := 0; i < 8; i++ {
			hostedTestExpectOK(t, h.admitJoin(hostedTestRequest(hostedTestAddr(i+1)), player, hostedTestBase))
		}
		hostedTestExpectStatus(t, h.admitJoin(hostedTestRequest(hostedTestAddr(9)), player, hostedTestBase), 429)
	})
	t.Run("address fresh players", func(t *testing.T) {
		h := hostedTestAny(t, false)
		for i := 0; i < 16; i++ {
			hostedTestExpectOK(t, h.admitJoin(hostedTestRequest("198.51.100.9:443"), hostedTestFP(2000+i), hostedTestBase))
		}
		hostedTestExpectStatus(t, h.admitJoin(hostedTestRequest("198.51.100.9:443"), hostedTestFP(9999), hostedTestBase), 429)
	})
	t.Run("global fresh keys", func(t *testing.T) {
		h := hostedTestAny(t, false)
		for i := 0; i < 120; i++ {
			hostedTestExpectOK(t, h.admitJoin(hostedTestRequest(hostedTestAddr(i+1)), hostedTestFP(3000+i), hostedTestBase))
		}
		hostedTestExpectStatus(t, h.admitJoin(hostedTestRequest(hostedTestAddr(201)), hostedTestFP(99999), hostedTestBase), 429)
	})
}

func TestHostedRejectedCreateDoesNotAllocateAddressBucket(t *testing.T) {
	h := hostedTestAny(t, false)
	player := hostedTestFP(1)
	for i := 0; i < 4; i++ {
		hostedTestExpectOK(t, h.admitCreate(hostedTestRequest(hostedTestAddr(i+1)), player, hostedTestBase))
	}
	// Rejected by the player cap from a fresh address; that address must stay at zero.
	hostedTestExpectStatus(t, h.admitCreate(hostedTestRequest("198.51.100.77:443"), player, hostedTestBase), 429)
	for i := 0; i < 8; i++ {
		hostedTestExpectOK(t, h.admitCreate(hostedTestRequest("198.51.100.77:443"), hostedTestFP(500+i), hostedTestBase))
	}
	hostedTestExpectStatus(t, h.admitCreate(hostedTestRequest("198.51.100.77:443"), hostedTestFP(999), hostedTestBase), 429)
}

func TestHostedRejectedCreateDoesNotAllocatePlayerBucket(t *testing.T) {
	h := hostedTestAny(t, false)
	for i := 0; i < 8; i++ {
		hostedTestExpectOK(t, h.admitCreate(hostedTestRequest("198.51.100.9:443"), hostedTestFP(600+i), hostedTestBase))
	}
	player := hostedTestFP(777)
	// Rejected by the address cap; the player's bucket must stay at zero.
	hostedTestExpectStatus(t, h.admitCreate(hostedTestRequest("198.51.100.9:443"), player, hostedTestBase), 429)
	for i := 0; i < 4; i++ {
		hostedTestExpectOK(t, h.admitCreate(hostedTestRequest(hostedTestAddr(50+i)), player, hostedTestBase))
	}
	hostedTestExpectStatus(t, h.admitCreate(hostedTestRequest(hostedTestAddr(60)), player, hostedTestBase), 429)
}

func TestHostedWindowsResetOnNewInterval(t *testing.T) {
	h := hostedTestAny(t, false)
	player := hostedTestFP(1)
	for i := 0; i < 4; i++ {
		hostedTestExpectOK(t, h.admitCreate(hostedTestRequest(hostedTestAddr(i+1)), player, hostedTestBase))
	}
	hostedTestExpectStatus(t, h.admitCreate(hostedTestRequest(hostedTestAddr(5)), player, hostedTestBase.Add(59*time.Minute)), 429)
	hostedTestExpectOK(t, h.admitCreate(hostedTestRequest(hostedTestAddr(5)), player, hostedTestBase.Add(time.Hour)))

	j := hostedTestAny(t, false)
	for i := 0; i < 8; i++ {
		hostedTestExpectOK(t, j.admitJoin(hostedTestRequest(hostedTestAddr(i+1)), player, hostedTestBase))
	}
	hostedTestExpectStatus(t, j.admitJoin(hostedTestRequest(hostedTestAddr(9)), player, hostedTestBase.Add(59*time.Second)), 429)
	hostedTestExpectOK(t, j.admitJoin(hostedTestRequest(hostedTestAddr(9)), player, hostedTestBase.Add(time.Minute)))
}

func TestHostedTimeMovedBackFails(t *testing.T) {
	h := hostedTestAny(t, false)
	player := hostedTestFP(1)
	later := hostedTestBase.Add(10 * time.Minute)
	hostedTestExpectOK(t, h.admitCreate(hostedTestRequest(hostedTestAddr(1)), player, later))
	hostedTestExpectStatus(t, h.admitCreate(hostedTestRequest(hostedTestAddr(2)), player, hostedTestBase.Add(9*time.Minute)), 429)
	// The backwards attempt must not have counted: three more fit under the cap.
	for i := 2; i <= 4; i++ {
		hostedTestExpectOK(t, h.admitCreate(hostedTestRequest(hostedTestAddr(i)), player, later))
	}
	hostedTestExpectStatus(t, h.admitCreate(hostedTestRequest(hostedTestAddr(5)), player, later), 429)
}

func TestHostedDirectInvalidAddresses(t *testing.T) {
	for _, remote := range []string{"", "192.0.2.1", "example.com:443", ":443", "192.0.2.1:99999", "[fe80::1%eth0]:443", "192.0.2.1:443:extra"} {
		h := hostedTestAny(t, false)
		hostedTestExpectStatus(t, h.admitCreate(hostedTestRequest(remote), hostedTestFP(1), hostedTestBase), 400)
		hostedTestExpectOK(t, h.admitCreate(hostedTestRequest("192.0.2.1:443"), hostedTestFP(1), hostedTestBase))
	}
	h := hostedTestAny(t, false)
	hostedTestExpectStatus(t, h.admitCreate(nil, hostedTestFP(1), hostedTestBase), 400)
}

func TestHostedDirectIPv4MappedSharesBucketWithIPv4(t *testing.T) {
	h := hostedTestAny(t, false)
	for i := 0; i < 8; i++ {
		hostedTestExpectOK(t, h.admitCreate(hostedTestRequest("[::ffff:192.0.2.55]:443"), hostedTestFP(700+i), hostedTestBase))
	}
	hostedTestExpectStatus(t, h.admitCreate(hostedTestRequest("192.0.2.55:443"), hostedTestFP(999), hostedTestBase), 429)
}

func TestHostedDirectIgnoresProxyHeaders(t *testing.T) {
	h := hostedTestAny(t, false)
	for i := 0; i < 8; i++ {
		req := hostedTestRequest("192.0.2.57:443")
		req.Header.Set("X-Waltz-Client-IP", fmt.Sprintf("203.0.113.%d", i+1))
		req.Header.Set("X-Forwarded-For", "junk")
		hostedTestExpectOK(t, h.admitCreate(req, hostedTestFP(800+i), hostedTestBase))
	}
	req := hostedTestRequest("192.0.2.57:443")
	req.Header.Set("X-Waltz-Client-IP", "not-an-ip")
	hostedTestExpectStatus(t, h.admitCreate(req, hostedTestFP(999), hostedTestBase), 429)
}

func hostedTestProxyRequest(proxyAddr, clientIP string) *http.Request {
	req := hostedTestRequest(proxyAddr)
	if clientIP != "" {
		req.Header.Set("X-Waltz-Client-IP", clientIP)
	}
	return req
}

func TestHostedProxiedMappedSharesBucketWithIPv4(t *testing.T) {
	h := hostedTestAny(t, true)
	for i := 0; i < 8; i++ {
		hostedTestExpectOK(t, h.admitCreate(hostedTestProxyRequest("10.0.0.1:443", "::ffff:192.0.2.56"), hostedTestFP(900+i), hostedTestBase))
	}
	// Same canonical client via a different proxy peer shares the bucket.
	hostedTestExpectStatus(t, h.admitCreate(hostedTestProxyRequest("10.0.0.2:443", "192.0.2.56"), hostedTestFP(999), hostedTestBase), 429)
}

func TestHostedProxiedInvalidHeaderValues(t *testing.T) {
	cases := map[string]*http.Request{}
	cases["missing"] = hostedTestProxyRequest("10.0.0.1:443", "")
	cases["empty"] = hostedTestProxyRequest("10.0.0.1:443", " ")
	two := hostedTestProxyRequest("10.0.0.1:443", "192.0.2.1")
	two.Header.Add("X-Waltz-Client-IP", "192.0.2.2")
	cases["two values"] = two
	cases["comma joined"] = hostedTestProxyRequest("10.0.0.1:443", "192.0.2.1,192.0.2.2")
	cases["zone"] = hostedTestProxyRequest("10.0.0.1:443", "fe80::1%eth0")
	cases["leading space"] = hostedTestProxyRequest("10.0.0.1:443", " 192.0.2.1")
	cases["trailing space"] = hostedTestProxyRequest("10.0.0.1:443", "192.0.2.1 ")
	cases["bad ip"] = hostedTestProxyRequest("10.0.0.1:443", "192.0.2.999")
	cases["hostname"] = hostedTestProxyRequest("10.0.0.1:443", "example.com")
	xffOnly := hostedTestRequest("10.0.0.1:443")
	xffOnly.Header.Set("X-Forwarded-For", "192.0.2.1")
	cases["forwarded-for only"] = xffOnly
	forwardedOnly := hostedTestRequest("10.0.0.1:443")
	forwardedOnly.Header.Set("Forwarded", "for=192.0.2.1")
	cases["forwarded only"] = forwardedOnly

	for name, req := range cases {
		t.Run(name, func(t *testing.T) {
			h := hostedTestAny(t, true)
			hostedTestExpectStatus(t, h.admitCreate(req, hostedTestFP(1), hostedTestBase), 400)
			// The invalid attempt must not have consumed the client bucket/player.
			hostedTestExpectOK(t, h.admitCreate(hostedTestProxyRequest("10.0.0.1:443", "192.0.2.1"), hostedTestFP(1), hostedTestBase))
		})
	}
}

func TestHostedProxiedIgnoresRemoteAddrAndForwardedFor(t *testing.T) {
	h := hostedTestAny(t, true)
	for i := 0; i < 8; i++ {
		req := hostedTestProxyRequest(fmt.Sprintf("10.0.0.%d:443", i+1), "2001:db8::1")
		req.Header.Set("X-Forwarded-For", fmt.Sprintf("203.0.113.%d", i+1))
		hostedTestExpectOK(t, h.admitCreate(req, hostedTestFP(1100+i), hostedTestBase))
	}
	hostedTestExpectStatus(t, h.admitCreate(hostedTestProxyRequest("10.9.9.9:443", "2001:db8::1"), hostedTestFP(999), hostedTestBase), 429)
}
