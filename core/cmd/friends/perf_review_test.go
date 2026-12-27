package main

import (
	"bytes"
	"compress/gzip"
	"encoding/json"
	"flag"
	"fmt"
	"math"
	"path/filepath"
	"runtime"
	"slices"
	"sync/atomic"
	"testing"
	"time"

	"github.com/zond/godip"

	"greatpowers/core/variants"
)

var reviewPerf = flag.Bool("review-perf", false, "run the Q21 review measurements")

var reviewMaps = []string{
	"classical", "classical-fva", "classical-gvi", "coldwar", "ancientmediterranean", "civilwar",
	"wwii", "southamerica4", "northseawars", "treatyofverdun", "hundred", "atlanticcolonies",
}

func reviewStore(t *testing.T) (*server, *atomic.Int64) {
	s, err := openRoomStore(filepath.Join(t.TempDir(), "rooms"), time.Hour, time.Hour, true)
	if err != nil {
		t.Fatal(err)
	}
	if s.hosted, err = newHostedAccess("any", "", true); err != nil {
		t.Fatal(err)
	}
	offset := &atomic.Int64{}
	s.now = func() time.Time { return time.Now().Add(time.Duration(offset.Load())) }
	return s, offset
}

func reviewRoom(t *testing.T, s *server, variant string, k int, start bool) string {
	entry, _ := variants.Get(variant)
	nations := entry.SortedNations()
	now := s.now().UnixMilli()
	host := fingerprint{1, byte(k), 1}
	v, err := s.create(host, fmt.Sprint("review-", k), now, &expandConfig{inviteOnly: true, variant: entry, nation: nations[0], minutes: 1})
	if err != nil {
		t.Fatal(err)
	}
	if !start {
		return v.ID
	}
	if _, err = s.join(fingerprint{1, byte(k), 2}, v.Code, now, string(nations[1]), true); err != nil {
		t.Fatal(err)
	}
	if _, err = s.start(host, v.ID, []byte("{}"), now); err != nil {
		t.Fatal(err)
	}
	return v.ID
}

func percentile(values []float64, p float64) float64 {
	slices.Sort(values)
	return values[int(math.Ceil(float64(len(values))*p))-1]
}

func TestReviewResolveAndSize(t *testing.T) {
	if !*reviewPerf {
		t.Skip("pass -review-perf")
	}
	for k, variant := range reviewMaps {
		s, _ := reviewStore(t)
		id := reviewRoom(t, s, variant, k, true)
		var times []float64
		for range 12 {
			r := s.rooms[id]
			if r.Save.Finished {
				break
			}
			movement := r.Save.Phase.Type == string(godip.Movement)
			g, err := r.restoreGame()
			if err != nil {
				t.Fatal(err)
			}
			begin := time.Now()
			if err = r.resolve(g, s.now().UnixMilli()); err != nil {
				t.Fatal(err)
			}
			if movement {
				times = append(times, float64(time.Since(begin).Microseconds())/1000)
			}
			if err = s.commit(r); err != nil {
				t.Fatal(err)
			}
		}
		r := s.rooms[id]
		begin := time.Now()
		view, err := r.view(0, s.now().UnixMilli())
		if err != nil {
			t.Fatal(err)
		}
		viewMillis := float64(time.Since(begin).Microseconds()) / 1000
		body, _ := json.Marshal(view)
		var packed bytes.Buffer
		z := gzip.NewWriter(&packed)
		z.Write(body)
		z.Close()
		legal, _ := json.Marshal(view.Legal)
		last, _ := json.Marshal(view.Last)
		t.Logf("map=%-20s resolve_ms mean=%.1f max=%.1f n=%d view_ms=%.2f body=%d gzip=%d legal=%d last=%d KB_per_min=%.0f",
			variant, mean(times), slices.Max(append(times, 0)), len(times), viewMillis, len(body), packed.Len(), len(legal), len(last), float64(len(body))*24/1024)
	}
}

func mean(v []float64) (sum float64) {
	for _, x := range v {
		sum += x / float64(len(v))
	}
	return sum
}

func TestReviewLockDelay(t *testing.T) {
	if !*reviewPerf {
		t.Skip("pass -review-perf")
	}
	for _, variant := range []string{"classical", *reviewSlow} {
		for run := 1; run <= 3; run++ {
			s, offset := reviewStore(t)
			var ids []string
			for k := range 15 {
				ids = append(ids, reviewRoom(t, s, variant, k, true))
			}
			waiting := reviewRoom(t, s, variant, 15, false)
			probe := func() float64 {
				begin := time.Now()
				s.mu.Lock()
				r := s.rooms[waiting]
				_, err := r.view(0, s.now().UnixMilli())
				s.mu.Unlock()
				if err != nil {
					t.Error(err)
				}
				return float64(time.Since(begin).Microseconds()) / 1000
			}
			var baseline, loaded []float64
			for range 200 {
				baseline = append(baseline, probe())
				time.Sleep(20 * time.Millisecond)
			}
			stop := make(chan struct{})
			done := make(chan struct{})
			go func() {
				defer close(done)
				ticker := time.NewTicker(250 * time.Millisecond)
				defer ticker.Stop()
				for {
					select {
					case <-stop:
						return
					case <-ticker.C:
						if err := s.tick(); err != nil {
							t.Error(err)
						}
					}
				}
			}()
			offset.Store(int64(61 * time.Second))
			begin := time.Now()
			for {
				loaded = append(loaded, probe())
				s.mu.Lock()
				left := 0
				for _, id := range ids {
					if s.rooms[id].Step < 2 {
						left++
					}
				}
				s.mu.Unlock()
				if left == 0 {
					break
				}
				if time.Since(begin) > time.Minute {
					t.Fatal("deadlines did not finish")
				}
				time.Sleep(20 * time.Millisecond)
			}
			window := time.Since(begin)
			close(stop)
			<-done
			var memory runtime.MemStats
			runtime.ReadMemStats(&memory)
			t.Logf("map=%s run=%d base_p95=%.2f p95=%.2f max=%.2f probes=%d window_ms=%d heapMB=%d",
				variant, run, percentile(baseline, .95), percentile(loaded, .95), percentile(loaded, 1), len(loaded), window.Milliseconds(), memory.HeapAlloc>>20)
		}
	}
}

var reviewSlow = flag.String("review-slow", "wwii", "slowest map from TestReviewResolveAndSize")
