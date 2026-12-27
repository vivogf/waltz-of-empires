package main

import (
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"math"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"
)

// Opt in explicitly. Never accepts external server addresses or identities.
func TestTableCapacity(t *testing.T) {
	if !*measureTables {
		t.Skip("pass -measure-tables to run the synchronized workload")
	}
	for _, people := range []int{3, 7} {
		for run := 1; run <= 3; run++ {
			t.Run(fmt.Sprintf("%dx16-run%d", people, run), func(t *testing.T) { measureTable(t, people) })
		}
	}
}

type capacitySeat struct{ token, addr, path string }

func measureTable(t *testing.T, people int) {
	s, err := openRoomStore(filepath.Join(t.TempDir(), "rooms"), time.Hour, time.Hour, true)
	if err != nil {
		t.Fatal(err)
	}
	s.hosted, err = newHostedAccess("any", "", true)
	if err != nil {
		t.Fatal(err)
	}
	tr, err := newTransport(transportOptions{bind: "127.0.0.1", port: 18766, proxy: true, hosted: true})
	if err != nil {
		t.Fatal(err)
	}
	h := httptest.NewServer(tr.wrap(s))
	defer h.Close()
	client := h.Client()
	client.Timeout = 10 * time.Second
	transport := client.Transport.(*http.Transport)
	transport.MaxIdleConnsPerHost = 128
	transport.MaxIdleConns = 128
	request := func(p capacitySeat, path, body string) (snapshot, int) {
		var v snapshot
		method := "GET"
		if body != "" {
			method = "POST"
		}
		req, err := http.NewRequest(method, h.URL+"/v1"+path, strings.NewReader(body))
		if err != nil {
			return v, -1
		}
		req.Header.Set("Authorization", "Bearer "+p.token)
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-Forwarded-Proto", "https")
		req.Header.Set("X-Waltz-Client-IP", p.addr)
		res, err := client.Do(req)
		if err != nil {
			return v, -2
		}
		defer res.Body.Close()
		data, err := io.ReadAll(res.Body)
		if err != nil {
			return v, -3
		}
		if res.StatusCode != 200 {
			return v, res.StatusCode
		}
		if json.Unmarshal(data, &v) != nil || v.ID == "" || v.State.GameID != v.ID || v.Table == nil {
			return v, -4
		}
		return v, 200
	}
	var seats []capacitySeat
	nations := []string{"France", "Germany", "Austria", "Italy", "England", "Russia", "Turkey"}
	for n := 0; n < 16; n++ {
		var v snapshot
		for i := 0; i < people; i++ {
			p := capacitySeat{token: key(), addr: fmt.Sprintf("192.0.2.%d", len(seats)+1)}
			path, body := "/join", tableJoinInput(v.Code, nations[i])
			if i == 0 {
				path = "/games"
				body = hostedCreateInput(newRequestID(), "classical", nations[i], 5)
				body = body[:len(body)-1] + `,"inviteOnly":true}`
			}
			var status int
			v, status = request(p, path, body)
			if status != 200 || v.Step != 0 {
				t.Fatalf("setup HTTP %d", status)
			}
			p.path = "/games/" + v.ID
			seats = append(seats, p)
		}
		p := seats[n*people]
		if first, status := request(p, p.path+"/start", "{}"); status != 200 || first.Step != 1 || len(first.People) != people {
			t.Fatalf("start %d", status)
		}
	}
	if _, status := request(seats[0], "/games", hostedCreateInput(newRequestID(), "classical", "France", 5)); status != 409 {
		t.Fatalf("17th room: %d", status)
	}
	type result struct {
		elapsed     float64
		status      int
		path, state string
	}
	results := make(chan result, 5*len(seats))
	start := time.Now().Add(50 * time.Millisecond)
	for k, ms := range []int{0, 2500, 3750, 5000, 7500} {
		for _, p := range seats {
			go func() {
				at := start.Add(time.Duration(ms) * time.Millisecond)
				time.Sleep(time.Until(at))
				path, body := p.path, ""
				if k == 2 {
					path += "/orders"
					body = `{"step":1,"orders":[]}`
				}
				v, status := request(p, path, body)
				elapsed := float64(time.Since(at).Microseconds()) / 1000
				hash := ""
				if status == 200 {
					if "/games/"+v.ID != p.path || v.Status != "running" || k < 2 && v.Step != 1 || k >= 3 && v.Step != 2 || k == 2 && !v.Ready && v.Step != 2 {
						status = -5
					}
					if k == 4 {
						v.State.Human = ""
						b, _ := json.Marshal(v.State)
						hash = string(b)
					}
				}
				results <- result{elapsed, status, p.path, hash}
			}()
		}
	}
	failures := map[int]int{}
	states := map[string]string{}
	var lat []float64
	timeout := time.After(30 * time.Second)
	for range cap(results) {
		select {
		case v := <-results:
			if v.state != "" {
				if prev := states[v.path]; prev != "" && prev != v.state {
					v.status = -6
				}
				states[v.path] = v.state
			}
			if v.status != 200 {
				failures[v.status]++
				v.elapsed = math.Inf(1)
			}
			lat = append(lat, v.elapsed)
		case <-timeout:
			t.Fatal("run exceeded 30s")
		}
	}
	slices.Sort(lat)
	p95 := lat[int(math.Ceil(float64(len(lat))*.95))-1]
	t.Logf("players=%d requests=%d p95=%.3f max=%.3f errors=%v", len(seats), len(lat), p95, lat[len(lat)-1], failures)
	if len(failures) != 0 || p95 >= 1000 {
		t.Error("did not meet local goal")
	}
}

var measureTables = flag.Bool("measure-tables", false, "run the local invitation-room load test")
