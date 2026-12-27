package main

import (
	"bytes"
	"testing"
)

func TestWindowsCredentialRoundTrip(t *testing.T) {
	const marker = "desktop integration test, not a credential"
	plain := []byte(marker)
	protected, err := protectSecret(plain)
	if err != nil {
		t.Fatal(err)
	}
	if bytes.Contains(protected, plain) {
		t.Fatal("DPAPI returned the test string in cleartext")
	}
	result, err := unprotectSecret(protected)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(result, plain) {
		t.Fatal("DPAPI changed the test value")
	}
}
