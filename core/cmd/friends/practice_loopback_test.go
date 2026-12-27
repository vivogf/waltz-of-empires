package main

import (
	"context"
	"crypto/subtle"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"testing"
	"time"
)

const practiceLoopbackHeader = "X-Waltz-Test-Relay"

// TestPracticeLoopbackFixtureProcess runs only in the explicitly launched test binary.
// Keep stdin open while the relay is in use. Stdout carries the chosen port once.
func TestPracticeLoopbackFixtureProcess(t *testing.T) {
	data := os.Getenv("WALTZ_PRACTICE_TEST_DATA")
	if data == "" {
		t.Skip("requires the practice test relay")
	}
	if !filepath.IsAbs(data) {
		t.Fatal("practice fixture requires an absolute test data directory")
	}

	var handshake [65]byte
	if _, err := io.ReadFull(os.Stdin, handshake[:]); err != nil ||
		handshake[64] != '\n' || !playID(string(handshake[:64]), 64) {
		t.Fatal("practice fixture relay handshake failed")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 45*time.Minute)
	defer cancel()
	go func() {
		_, _ = io.Copy(io.Discard, os.Stdin)
		cancel()
	}()

	moderation, err := openPlayModerationMode(data, time.Now(), true, true)
	if err != nil {
		t.Fatal("practice fixture moderation setup failed")
	}
	defer moderation.close()
	game, err := openRoomStoreMode(data, 24*time.Hour, 24*time.Hour, true, moderation)
	if err != nil {
		t.Fatal("practice fixture room setup failed")
	}
	game.hosted, err = newHostedAccess("any", "", true)
	if err != nil {
		t.Fatal("practice fixture hosted setup failed")
	}
	game.chat.behindProxy = true

	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal("practice fixture loopback bind failed")
	}
	defer listener.Close()

	relayTransport := transport{hosted: true, proxy: true}
	relayHandler := withLocalHealth(relayTransport.wrap(game))
	server := &http.Server{
		Handler: http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
			values := req.Header.Values(practiceLoopbackHeader)
			if !loopbackPeer(req) || len(values) != 1 ||
				subtle.ConstantTimeCompare([]byte(values[0]), handshake[:64]) != 1 {
				http.NotFound(w, req)
				return
			}
			req.Header.Del(practiceLoopbackHeader)
			relayHandler.ServeHTTP(w, req)
		}),
		ErrorLog:       log.New(io.Discard, "", 0),
		ReadTimeout:    5 * time.Second,
		WriteTimeout:   15 * time.Second,
		IdleTimeout:    30 * time.Second,
		MaxHeaderBytes: 8192,
	}
	defer server.Close()
	served := make(chan error, 1)
	go func() { served <- server.Serve(listener) }()
	if _, err := fmt.Fprintln(os.Stdout, listener.Addr().(*net.TCPAddr).Port); err != nil {
		t.Fatal("practice fixture cannot signal readiness")
	}

	ticker := time.NewTicker(250 * time.Millisecond)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			shutdown, stop := context.WithTimeout(context.Background(), 2*time.Second)
			_ = server.Shutdown(shutdown)
			stop()
			return
		case err := <-served:
			if !errors.Is(err, http.ErrServerClosed) {
				t.Fatal("practice fixture listener stopped")
			}
			return
		case <-ticker.C:
			if game.tick() != nil {
				t.Fatal("practice fixture room tick failed")
			}
		}
	}
}
