package main

import (
	"github.com/zond/godip"
	"greatpowers/core/internal/game"
	"slices"
)

// Only new invitation rooms opt in. Seat numbers never change: they also
// address private chat and idempotent order receipts.
type invitation struct {
	Host   int
	Paused string
	Vote   string
	Seats  []participation
}
type participation struct {
	Missed    int
	Bot       bool
	Returning bool
	Agreed    bool
}
type tableView struct {
	Computer  []string `json:"computer"`
	Host      string   `json:"host"`
	Paused    string   `json:"paused"`
	Vote      string   `json:"vote"`
	Limit     int      `json:"limit"`
	Missed    int      `json:"missed"`
	Active    []string `json:"active"`
	Bots      []string `json:"bots"`
	Returning []string `json:"returning"`
	Agreed    []string `json:"agreed"`
}

func (r room) hostIndex() int {
	if r.Invite != nil {
		return r.Invite.Host
	}
	return 0
}

func (r room) missLimit() int {
	if r.phaseMinutes() <= 5 {
		return 3
	}
	return 2
}

func (r room) validInvite() bool {
	p := r.Invite
	if p == nil {
		return true
	}
	if r.Expanded == nil || len(p.Seats) != len(r.Expanded.Seats) || p.Host < 0 || p.Host >= len(p.Seats) || r.Automatic {
		return false
	}
	if r.Step > 0 && (r.Code != "" || len(p.Seats) < 2 || r.ExpiresAt != 0) {
		return false
	}
	if r.Step == 0 && !r.Cancelled && r.Code == "" {
		return false
	}
	if p.Paused != "" && p.Paused != "empty" && p.Paused != "vote" && p.Paused != "watch" {
		return false
	}
	if p.Vote != "" && p.Vote != "pause" && p.Vote != "draw" {
		return false
	}
	if (p.Paused != "" || p.Vote != "") && (r.Step == 0 || r.Save.Finished) {
		return false
	}
	if p.Paused != "" && (r.Deadline != 0 || p.Vote != "") {
		return false
	}
	if r.Step > 0 && !r.Save.Finished && p.Paused == "" && r.Deadline <= 0 {
		return false
	}
	for _, s := range p.Seats {
		if s.Missed < 0 || s.Missed > r.missLimit() || s.Returning && !s.Bot || s.Agreed && (p.Vote == "" || s.Bot) || r.Step == 0 && s != (participation{}) {
			return false
		}
	}
	return true
}

// A failed commit must leave the in-memory room unchanged.
func (r *room) editInvite() {
	if r.Invite != nil {
		p := *r.Invite
		p.Seats = slices.Clone(p.Seats)
		r.Invite = &p
	}
}

func (r room) proxy(i int) bool { return r.Invite != nil && r.Invite.Seats[i].Bot }

func (r room) alive(i int) bool {
	nation := string(r.nation(i))
	for _, n := range r.Save.SupplyCenters {
		if n == nation {
			return true
		}
	}
	for _, u := range r.Save.Units {
		if u.Nation == nation {
			return true
		}
	}
	for _, u := range r.Save.Dislodgeds {
		if u.Nation == nation {
			return true
		}
	}
	return false
}

func (r room) tableView(i int) *tableView {
	p := r.Invite
	if p == nil {
		return nil
	}
	v := &tableView{Computer: []string{}, Host: string(r.nation(p.Host)), Paused: p.Paused, Vote: p.Vote, Limit: r.missLimit(), Missed: p.Seats[i].Missed,
		Active: []string{}, Bots: []string{}, Returning: []string{}, Agreed: []string{}}
	seated := r.seatedNations()
	for _, n := range r.entry().SortedNations() {
		if !slices.Contains(seated, string(n)) {
			v.Computer = append(v.Computer, string(n))
		}
	}
	for j, s := range p.Seats {
		if !r.alive(j) {
			continue
		}
		n := string(r.nation(j))
		if s.Bot {
			v.Bots = append(v.Bots, n)
		} else {
			v.Active = append(v.Active, n)
		}
		if s.Returning {
			v.Returning = append(v.Returning, n)
		}
		if s.Agreed {
			v.Agreed = append(v.Agreed, n)
		}
	}
	return v
}

func (p *invitation) clearVote() {
	p.Vote = ""
	for j := range p.Seats {
		p.Seats[j].Agreed = false
	}
}

func (r *room) stopIfEmpty() bool {
	if r.Invite == nil || r.Save.Finished {
		return false
	}
	anyAlive := false
	for i, s := range r.Invite.Seats {
		if !r.alive(i) {
			continue
		}
		if !s.Bot || s.Returning {
			return false
		}
		anyAlive = true
	}
	r.Invite.clearVote()
	r.Invite.Paused = "empty"
	if !anyAlive {
		r.Invite.Paused = "watch"
	}
	r.Deadline = 0
	return true
}

// Only an actionable Movement deadline counts. Holding intentionally
// with an empty, confirmed order list is still a human turn.
func (r *room) missedDeadline(g *game.Game) bool {
	if r.Invite == nil || r.Save.Phase.Type != string(godip.Movement) {
		return false
	}
	r.editInvite()
	for i := range r.Invite.Seats {
		if r.ready(g, i) {
			continue
		}
		s := &r.Invite.Seats[i]
		s.Missed++
		if s.Missed >= r.missLimit() {
			s.Bot = true
		}
	}
	return r.stopIfEmpty()
}

func (r *room) afterPhase() {
	if r.Invite == nil {
		return
	}
	r.Invite.clearVote()
	for i, s := range r.Invite.Seats {
		if s.Returning {
			r.Invite.Seats[i] = participation{}
		}
	}
}

type tableAction struct {
	Step   int    `json:"step"`
	Action string `json:"action"`
	Nation string `json:"nation"`
}

func (s *server) control(player fingerprint, id string, body []byte, now int64) (snapshot, error) {
	r, ok := s.rooms[id]
	i := r.seat(player)
	if !ok || s.hosted == nil || r.Invite == nil || i < 0 {
		return snapshot{}, notFound
	}
	var a tableAction
	if !decode(body, &a) || a.Action == "" {
		return snapshot{}, badRequest
	}
	if err := s.expireRoom(r, now); err != nil {
		return snapshot{}, err
	}
	r = s.rooms[id]
	if a.Step != r.Step {
		return snapshot{}, conflict
	}
	if r.status(now) == "running" && r.Invite.Paused == "" && r.alive(i) && !r.Invite.Seats[i].Bot && a.Action == "resume" {
		return r.view(i, now)
	}
	r.editInvite()
	if err := r.applyAction(i, a, now); err != nil {
		return snapshot{}, err
	}
	if err := s.commit(r); err != nil {
		return snapshot{}, err
	}
	return r.view(i, now)
}

func (r *room) applyAction(i int, a tableAction, now int64) error {
	p := r.Invite
	if a.Action == "host" {
		if r.Practice != nil || r.status(now) != "waiting" || i != p.Host {
			return conflict
		}
		j := slices.Index(r.seatedNations(), a.Nation)
		if j < 0 {
			return badRequest
		}
		p.Host = j
		return nil
	}
	if r.status(now) != "running" {
		return conflict
	}
	seat := &p.Seats[i]
	if p.Paused != "" {
		if p.Paused == "watch" {
			if a.Action != "watch" {
				return conflict
			}
			p.Paused = ""
			g, err := r.restoreGame()
			if err != nil {
				return err
			}
			return r.resolve(g, now)
		}
		if a.Action != "resume" || !r.alive(i) || p.Paused == "vote" && seat.Bot {
			return conflict
		}
		*seat = participation{}
		p.Paused = ""
		r.Deadline = now + r.PhaseMillis
		return nil
	}
	if !r.alive(i) {
		return conflict
	}
	if seat.Bot {
		if a.Action != "return" {
			return conflict
		}
		seat.Returning = true
		return nil
	}
	switch a.Action {
	case "delegate":
		p.clearVote()
		seat.Bot = true
		if r.stopIfEmpty() {
			return nil
		}
		g, err := r.restoreGame()
		if err != nil {
			return err
		}
		if r.allReady(g) {
			return r.resolve(g, now)
		}
	case "reject":
		p.clearVote()
	case "pause", "draw":
		if p.Vote != "" && p.Vote != a.Action {
			return conflict
		}
		p.Vote = a.Action
		seat.Agreed = true
		for j, s := range p.Seats {
			if !s.Bot && r.alive(j) && !s.Agreed {
				return nil
			}
		}
		p.clearVote()
		r.Deadline = 0
		if a.Action == "pause" {
			p.Paused = "vote"
		} else {
			r.Save.Draw, r.Save.Finished, r.ClosedAt = true, true, now
			r.Save.PendingOrders = map[string][][]string{}
		}
	case "watch":
		return conflict
	default:
		return badRequest
	}
	return nil
}
