package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"strings"
	"time"

	"github.com/zond/godip"

	"greatpowers/core/internal/game"
	"greatpowers/core/variants"
)

const autoPause = time.Second

var (
	nationTaken = problem{409, "nation_unavailable"}
	createDiff  = problem{409, "create_conflict"}
	roomLimit   = problem{409, "hosted_room_capacity"}
)

type createInput struct {
	InviteOnly    bool            `json:"inviteOnly"`
	RequestID     string          `json:"requestId"`
	Variant       json.RawMessage `json:"variant"`
	Nation        json.RawMessage `json:"nation"`
	PhaseMinutes  json.RawMessage `json:"phaseMinutes"`
	PracticeGuest json.RawMessage `json:"practiceGuest"`
}

type expandConfig struct {
	inviteOnly    bool
	variant       *variants.Entry
	nation        godip.Nation
	minutes       int
	practiceGuest fingerprint
}

type expandedSeat struct {
	Player   fingerprint
	Nation   godip.Nation
	Accepted receipt
}

type expandedRoom struct {
	Seats []expandedSeat
}

type ExpandedSnapshot struct {
	Table        *tableView `json:"table,omitempty"`
	PhaseMinutes int        `json:"phaseMinutes"`
	People       []string   `json:"people"`
	Confirmed    []string   `json:"confirmed"`
	Available    []string   `json:"available"`
	InviteCode   string     `json:"inviteCode"`
}

type lobbyPreview struct {
	RoomID       string   `json:"roomId,omitempty"`
	InviteOnly   bool     `json:"inviteOnly,omitempty"`
	Variant      string   `json:"variant"`
	PhaseMinutes int      `json:"phaseMinutes"`
	Status       string   `json:"status"`
	Available    []string `json:"available"`
	People       []string `json:"people"`
}

func phaseMinutesAllowed(minutes int) bool {
	return minutes == 1 || minutes == 5 || minutes == 60 || minutes == 720 || minutes == 1440
}

func expandedConfig(in createInput, hosted bool) (*expandConfig, error) {
	if !in.InviteOnly && in.Variant == nil && in.Nation == nil && in.PhaseMinutes == nil {
		return nil, nil
	}
	var variant, nation string
	var minutes int
	if !hosted || json.Unmarshal(in.Variant, &variant) != nil ||
		json.Unmarshal(in.Nation, &nation) != nil || json.Unmarshal(in.PhaseMinutes, &minutes) != nil ||
		!phaseMinutesAllowed(minutes) {
		return nil, badRequest
	}
	entry, ok := variants.GetFriends(variant)
	if !ok || !entry.HasNation(godip.Nation(nation)) {
		return nil, badRequest
	}
	return &expandConfig{inviteOnly: in.InviteOnly, variant: entry, nation: godip.Nation(nation), minutes: minutes}, nil
}

func (r room) sameCreation(cfg *expandConfig) bool {
	if cfg == nil {
		return r.Expanded == nil
	}
	var guest fingerprint
	if r.Practice != nil {
		guest = r.Practice.Guest
	}
	return r.Expanded != nil && (r.Invite != nil) == cfg.inviteOnly && guest == cfg.practiceGuest &&
		r.Save.Variant == cfg.variant.ID &&
		r.nation(0) == cfg.nation &&
		r.PhaseMillis == int64(cfg.minutes)*time.Minute.Milliseconds()
}

func (r room) owner() fingerprint {
	if r.Expanded != nil {
		return r.Expanded.Seats[0].Player
	}
	return r.Players[0]
}

func (r room) seatCount() int {
	if r.Expanded != nil {
		return len(r.Expanded.Seats)
	}
	if r.Step > 0 {
		return 2
	}
	return 1
}

func (r room) nation(i int) godip.Nation {
	if r.Expanded != nil {
		return r.Expanded.Seats[i].Nation
	}
	return powers[i]
}

func (r room) receipt(i int) receipt {
	if r.Expanded != nil {
		return r.Expanded.Seats[i].Accepted
	}
	return r.Accepted[i]
}

func (r *room) addSeat(seat expandedSeat) int {
	seats := make([]expandedSeat, len(r.Expanded.Seats)+1)
	copy(seats, r.Expanded.Seats)
	seats[len(seats)-1] = seat
	r.Expanded = &expandedRoom{Seats: seats}
	if r.Invite != nil {
		r.editInvite()
		r.Invite.Seats = append(r.Invite.Seats, participation{})
	}
	return len(seats) - 1
}

func (r *room) setReceipt(i int, accepted receipt) {
	if r.Expanded == nil {
		r.Accepted[i] = accepted
		return
	}
	seats := append([]expandedSeat(nil), r.Expanded.Seats...)
	seats[i].Accepted = accepted
	r.Expanded = &expandedRoom{Seats: seats}
}

func (r room) seatedNations() []string {
	people := make([]string, r.seatCount())
	for i := range people {
		people[i] = string(r.nation(i))
	}
	return people
}

func (r room) phaseMinutes() int {
	if r.Expanded == nil {
		return 0
	}
	return int(r.PhaseMillis / time.Minute.Milliseconds())
}

func (r room) entry() *variants.Entry {
	if r.Expanded == nil {
		return classical
	}
	entry, _ := variants.GetFriends(r.Save.Variant)
	return entry
}

func (r room) available(now int64) []string {
	available := []string{}
	status := r.status(now)
	if r.Code == "" || status != "waiting" && status != "running" {
		return available
	}
	if r.Practice != nil {
		if status == "waiting" && r.seatCount() == 1 {
			return []string{string(godip.France)}
		}
		return available
	}
	if r.Expanded == nil {
		if status == "waiting" {
			return []string{string(powers[1])}
		}
		return available
	}
	alive := map[string]bool{}
	for _, unit := range r.Save.Units {
		alive[unit.Nation] = true
	}
	for _, unit := range r.Save.Dislodgeds {
		alive[unit.Nation] = true
	}
	for _, nation := range r.Save.SupplyCenters {
		alive[nation] = true
	}
	for _, name := range r.seatedNations() {
		delete(alive, name)
	}
	for _, nation := range r.entry().SortedNations() {
		if alive[string(nation)] {
			available = append(available, string(nation))
		}
	}
	return available
}

func (r *room) start(now int64) {
	r.Step, r.Deadline = 1, now+r.PhaseMillis
	// Expanded rooms keep the same code while they have living unclaimed nations.
	if r.Expanded == nil || r.Invite != nil {
		r.Code = ""
	}
	r.ExpiresAt = 0
}

func normalizeCode(code string) string {
	return strings.ToUpper(strings.TrimSpace(code))
}

func (s *server) preview(req *http.Request, player fingerprint, clock time.Time, body []byte) (lobbyPreview, error) {
	now := clock.UnixMilli()
	if s.hosted == nil {
		return lobbyPreview{}, notFound
	}
	if err := s.hosted.admitJoin(req, player, clock); err != nil {
		return lobbyPreview{}, err
	}
	var in struct {
		Code string `json:"code"`
	}
	if !decode(body, &in) || in.Code == "" {
		return lobbyPreview{}, badRequest
	}
	code := normalizeCode(in.Code)
	if !roomCode.MatchString(code) {
		return lobbyPreview{}, notFound
	}
	for _, r := range s.rooms {
		if r.Code != code || r.practiceExpired(now) || r.Practice != nil && r.Practice.Guest != player {
			continue
		}
		if err := s.expireRoom(r, now); err != nil {
			return lobbyPreview{}, err
		}
		r = s.rooms[r.ID]
		available := r.available(now)
		if len(available) == 0 {
			break
		}
		preview := lobbyPreview{Variant: r.Save.Variant, PhaseMinutes: r.phaseMinutes(), Status: r.status(now), Available: available, People: r.seatedNations()}
		if r.Invite != nil {
			preview.RoomID, preview.InviteOnly = r.ID, true
		}
		return preview, nil
	}
	return lobbyPreview{}, notFound
}

func (s *server) start(player fingerprint, id string, body []byte, now int64) (snapshot, error) {
	r, exists := s.rooms[id]
	if s.hosted == nil || !exists || r.Expanded == nil || r.seat(player) != r.hostIndex() {
		return snapshot{}, notFound
	}
	var in struct{}
	if bytes.Equal(bytes.TrimSpace(body), []byte("null")) || !decode(body, &in) {
		return snapshot{}, badRequest
	}
	status := r.status(now)
	if status == "running" || status == "finished" {
		if err := s.expireRoom(r, now); err != nil {
			return snapshot{}, err
		}
		return s.rooms[id].view(r.hostIndex(), now)
	}
	if status != "waiting" || r.Invite != nil && r.seatCount() < 2 {
		return snapshot{}, conflict
	}
	r.start(now)
	if err := s.commit(r); err != nil {
		return snapshot{}, err
	}
	return r.view(r.hostIndex(), now)
}

func (r room) restoreGame() (*game.Game, error) {
	entry := r.entry()
	if entry == nil {
		return nil, badRequest
	}
	return game.FromSave(r.ID, entry, r.Save)
}
