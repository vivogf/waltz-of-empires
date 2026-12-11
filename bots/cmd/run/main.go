// Command run plays a batch of games and writes one CSV row per game.
package main

import (
	"encoding/csv"
	"flag"
	"fmt"
	"log"
	"os"
	"os/exec"
	"runtime"
	"sort"
	"strings"
	"sync"
	"time"

	"dipbots/engine"

	"github.com/zond/godip"
)

func main() {
	exp := flag.String("exp", "1v6", "1v6 | 2v5 | aa | dvr | c1 | prod1v6 | prodaa")
	level := flag.String("level", "normal", "product bot: easy | normal | hard")
	variant := flag.String("variant", "classical", "registered product variant id (non-classical requires prodaa)")
	games := flag.Int("games", 504, "number of games")
	cand := flag.Int("cand", 20, "search: own candidates")
	samples := flag.Int("samples", 10, "search: opponent samples per candidate")
	depth := flag.Int("depth", 1, "search: extra movement phases in rollout")
	maxYear := flag.Int("maxyear", 0, "last year played (0: classical 1915; other maps registry lastYear)")
	seed0 := flag.Int64("seed0", 1000000, "seed of game 0")
	workers := flag.Int("workers", min(4, runtime.NumCPU()), "parallel games (1–4)")
	out := flag.String("out", "", "CSV path")
	flag.Parse()
	if *games <= 0 || *workers < 1 || *workers > 4 || *out == "" {
		log.Fatal("require games > 0, workers 1–4 and -out")
	}

	v, year, err := selectVariant(*exp, *variant, *maxYear)
	if err != nil {
		log.Fatal(err)
	}
	*maxYear = year
	nats := v.Nations
	m, err := newMatch(*exp, *level, v, *seed0, *cand, *samples, *depth)
	if err != nil {
		log.Fatal(err)
	}
	commit, err := exec.Command("git", "rev-parse", "HEAD").Output()
	if err != nil {
		log.Fatalf("read run commit: %v", err)
	}
	log.Printf("START timestamp=%s commit=%s exp=%s level=%s games=%d maxyear=%d seed0=%d workers=%d variant=%s",
		time.Now().UTC().Format(time.RFC3339Nano), strings.TrimSpace(string(commit)),
		*exp, *level, *games, *maxYear, *seed0, *workers, *variant)

	f, err := os.Create(*out)
	if err != nil {
		log.Fatal(err)
	}
	w := csv.NewWriter(f)
	head := []string{"game", "seed", "test_seats", "winner", "end_year", "secs", "test_think_median", "test_think_max"}
	for _, n := range nats {
		head = append(head, "sc_"+string(n))
	}
	for _, n := range nats {
		head = append(head, "sos_"+string(n))
	}
	if err := w.Write(head); err != nil {
		log.Fatal(err)
	}

	var mu sync.Mutex
	jobs := make(chan int)
	var wg sync.WaitGroup
	start := time.Now()
	done := 0
	for k := 0; k < *workers; k++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for g := range jobs {
				t0 := time.Now()
				seed := *seed0 + int64(g)
				res, err := engine.Play(v, m.botsFor(g), seed, *maxYear)
				if err != nil {
					log.Fatalf("game %d seed %d: %v", g, seed, err)
				}
				var thinks []float64
				var seatNames []string
				for _, n := range m.seats(g) {
					seatNames = append(seatNames, string(n))
					for _, ph := range res.Phases {
						if ph.Type == godip.Movement {
							thinks = append(thinks, ph.Think[n])
						}
					}
				}
				sort.Float64s(thinks)
				row := []string{fmt.Sprint(g), fmt.Sprint(seed), strings.Join(seatNames, "+"), string(res.Winner),
					fmt.Sprint(res.EndYear), fmt.Sprintf("%.2f", time.Since(t0).Seconds()),
					fmt.Sprintf("%.4f", thinks[len(thinks)/2]), fmt.Sprintf("%.4f", thinks[len(thinks)-1])}
				for _, n := range nats {
					row = append(row, fmt.Sprint(res.SCs[n]))
				}
				for _, n := range nats {
					row = append(row, fmt.Sprintf("%.5f", res.SoS(n)))
				}
				mu.Lock()
				if err := w.Write(row); err != nil {
					log.Fatal(err)
				}
				w.Flush()
				if err := w.Error(); err != nil {
					log.Fatal(err)
				}
				done++
				if done%25 == 0 || done == *games {
					el := time.Since(start)
					log.Printf("%s: %d/%d games, %v elapsed, ETA %v", *exp, done, *games, el.Round(time.Second),
						(el / time.Duration(done) * time.Duration(*games-done)).Round(time.Second))
				}
				mu.Unlock()
			}
		}()
	}
	for g := 0; g < *games; g++ {
		jobs <- g
	}
	close(jobs)
	wg.Wait()
	if err := f.Close(); err != nil {
		log.Fatal(err)
	}
	log.Printf("END exp=%s level=%s games=%d elapsed=%s", *exp, *level, done, time.Since(start).Round(time.Second))
}
