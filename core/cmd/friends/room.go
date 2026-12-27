package main

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/base32"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"regexp"
	"sync/atomic"
	"time"

	"github.com/zond/godip"

	"greatpowers/core/internal/game"
	"greatpowers/core/variants"
)

var classical, _ = variants.GetFriends("classical")
var roomCode = regexp.MustCompile(`^[A-Z2-7]{8}$`)
var powers = [2]godip.Nation{godip.France, godip.Germany}

const maxPhasesPerResolution = 8

type fingerprint [sha256.Size]byte

type receipt struct {
	Step   int
	Digest fingerprint
}

// Store seats, deadline and receipts with the board: a restart must never
// pair a new position with the old step or forget a confirmed order.
type room struct {
	Invite      *invitation   `json:",omitempty"`
	Practice    *practiceRoom `json:",omitempty"`
	ID          string
	Players     [2]fingerprint
	RequestID   string
	Cancelled   bool `json:",omitempty"`
	Code        string
	ExpiresAt   int64
	Step        int
	Deadline    int64
	PhaseMillis int64
	Accepted    [2]receipt
	Save        game.SaveFile
	Last        *game.ReplayView
	Expanded    *expandedRoom `json:",omitempty"`
	Automatic   bool          `json:",omitempty"`
	ClosedAt    int64         `json:",omitempty"`
	archived    *atomic.Bool
}

type snapshot struct {
	ID            string           `json:"id"`
	Status        string           `json:"status"`
	Code          string           `json:"code"`
	ExpiresAt     int64            `json:"expiresAt"`
	Step          int              `json:"step"`
	Deadline      int64            `json:"deadline"`
	Ready         bool             `json:"ready"`
	OpponentReady bool             `json:"opponentReady"`
	State         game.StateView   `json:"state"`
	Legal         game.TreeView    `json:"legal"`
	Last          *game.ReplayView `json:"last"`
	*ExpandedSnapshot
}

func newRoom(player fingerprint, request string, now int64, phase, invite time.Duration, cfg *expandConfig) (room, error) {
	var id [16]byte
	var code [5]byte
	var seed [8]byte
	rand.Read(id[:])
	rand.Read(code[:])
	rand.Read(seed[:])
	r := room{ID: hex.EncodeToString(id[:]), RequestID: request,
		Code: base32.StdEncoding.EncodeToString(code[:]), ExpiresAt: now + invite.Milliseconds(),
		PhaseMillis: phase.Milliseconds(), archived: &atomic.Bool{}}
	entry := classical
	if cfg == nil {
		r.Players[0] = player
	} else {
		entry = cfg.variant
		if cfg.inviteOnly {
			r.Invite = &invitation{Seats: []participation{{}}}
		}
		r.PhaseMillis = int64(cfg.minutes) * time.Minute.Milliseconds()
		r.Expanded = &expandedRoom{Seats: []expandedSeat{{Player: player, Nation: cfg.nation}}}
	}
	g, err := game.New(r.ID, entry, game.Config{Variant: entry.ID, Seed: int64(binary.BigEndian.Uint64(seed[:]))})
	if err != nil {
		return room{}, err
	}
	r.Save = g.Save()
	return r, nil
}

func (r room) seat(player fingerprint) int {
	if r.Expanded != nil {
		for i, seat := range r.Expanded.Seats {
			if seat.Player == player {
				return i
			}
		}
		return -1
	}
	if r.Players[0] == player {
		return 0
	}
	if r.Step > 0 && r.Players[1] == player {
		return 1
	}
	return -1
}

func (r room) status(now int64) string {
	switch {
	case r.Cancelled:
		return "cancelled"
	case r.Save.Finished:
		return "finished"
	case r.Step > 0:
		return "running"
	case now >= r.ExpiresAt:
		return "expired"
	default:
		return "waiting"
	}
}

func (r room) ready(g *game.Game, i int) bool {
	return r.proxy(i) || r.receipt(i).Step == r.Step || len(g.LegalTree(r.nation(i)).Tree) == 0
}

func (r room) view(i int, now int64) (snapshot, error) {
	g, err := r.restoreGame()
	if err != nil {
		return snapshot{}, err
	}
	v := snapshot{ID: r.ID, Status: r.status(now), Step: r.Step, Deadline: r.Deadline,
		State: g.View(), Legal: g.LegalTree(r.nation(i)), Last: r.Last}
	v.State.Seed = 0
	v.State.Human = string(r.nation(i))
	for nation := range v.State.PendingOrders {
		if nation != v.State.Human {
			delete(v.State.PendingOrders, nation)
		}
	}
	if r.Expanded != nil {
		v.ExpandedSnapshot = &ExpandedSnapshot{
			Table:        r.tableView(i),
			PhaseMinutes: r.phaseMinutes(),
			People:       r.seatedNations(),
			Confirmed:    []string{},
			Available:    r.available(now),
		}
		if len(v.Available) > 0 {
			v.InviteCode = r.Code
		}
	}
	switch v.Status {
	case "waiting":
		v.Code, v.ExpiresAt = r.Code, r.ExpiresAt
	case "running":
		v.OpponentReady = true
		for seat := range r.seatCount() {
			ready := r.ready(g, seat)
			if seat == i {
				v.Ready = ready
			} else {
				v.OpponentReady = v.OpponentReady && ready
			}
			if ready && !r.proxy(seat) && r.Expanded != nil {
				v.Confirmed = append(v.Confirmed, string(r.nation(seat)))
			}
		}
	}
	return v, nil
}

type submission struct {
	Step   int        `json:"step"`
	Orders [][]string `json:"orders"`
}

func (r *room) submit(i int, in submission, now int64) error {
	b, _ := json.Marshal(in.Orders)
	received := receipt{Step: in.Step, Digest: sha256.Sum256(b)}
	if r.receipt(i) == received {
		return nil
	}
	if r.status(now) != "running" || in.Step != r.Step || now >= r.Deadline {
		return conflict
	}
	g, err := r.restoreGame()
	if err != nil {
		return err
	}
	if r.ready(g, i) {
		return conflict
	}
	if g.Submit(r.nation(i), in.Orders).Accepted != len(in.Orders) {
		return invalidOrders
	}
	r.setReceipt(i, received)
	if r.Invite != nil && r.Save.Phase.Type == string(godip.Movement) {
		r.editInvite()
		r.Invite.Seats[i].Missed = 0
	}
	if r.allReady(g) {
		return r.resolve(g, now)
	}
	r.Save = g.Save()
	return nil
}

func (r room) allReady(g *game.Game) bool {
	for i := range r.seatCount() {
		if !r.ready(g, i) {
			return false
		}
	}
	return true
}

func (r room) needsOrders(g *game.Game) bool {
	for i := range r.seatCount() {
		if !r.proxy(i) && len(g.LegalTree(r.nation(i)).Tree) > 0 {
			return true
		}
	}
	return false
}

func (r *room) resolve(g *game.Game, now int64) error {
	r.editInvite()
	before := g.View()
	before.Seed = 0
	before.PendingOrders = map[string][][]string{}
	last := &game.ReplayView{Turn: r.Step - 1, Turns: r.Step, Before: &before}
	r.Automatic = false
	for phase := 0; phase < maxPhasesPerResolution; phase++ {
		// Supplying an explicit empty list uses the judge's default orders.
		// Apply it afresh even for empty phases and for eliminated players.
		for i := range r.seatCount() {
			n := r.nation(i)
			if _, ok := g.Pending[n]; !ok && (!r.proxy(i) || r.receipt(i).Step == r.Step && phase == 0) {
				g.Pending[n] = [][]string{}
			}
		}
		rep, err := g.AdvancePhase()
		if err != nil {
			return err
		}
		for i := range r.seatCount() {
			if !r.proxy(i) {
				delete(rep.BotThinkMs, string(r.nation(i)))
			}
		}
		last.Phases = append(last.Phases, rep)
		r.afterPhase()
		if r.Invite != nil {
			r.Save = g.Save()
			if r.stopIfEmpty() {
				break
			}
		}
		if g.Finished || r.needsOrders(g) {
			break
		}
		if phase+1 == maxPhasesPerResolution && r.Invite == nil {
			r.Automatic = true
		}
	}
	r.Save, r.Last = g.Save(), last
	r.Step++
	r.Deadline = now + r.PhaseMillis
	if r.Invite != nil && r.Invite.Paused != "" {
		r.Deadline = 0
	}
	if r.Automatic {
		r.Deadline = now + autoPause.Milliseconds()
	}
	if g.Finished {
		r.Deadline = 0
		r.ClosedAt = now
	}
	return nil
}
