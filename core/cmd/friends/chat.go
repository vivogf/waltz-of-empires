package main

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

const (
	chatPageSize       = 30
	chatKeyBytes       = 2 << 10
	chatBodyBytes      = 4 << 10
	chatHTTPBytes      = 6 << 10
	chatSeatMessages   = 128
	chatSeatBodyBudget = 192 << 10 // bytes in the stored base64 representation
)

var (
	chatRoomID       = regexp.MustCompile("^[0-9a-f]{32}$")
	chatMessageID    = regexp.MustCompile("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
	chatPacketTooBig = problem{413, "chat_packet_too_large"}
	chatKeyConflict  = problem{409, "chat_key_conflict"}
	chatIDConflict   = problem{409, "chat_id_conflict"}
	chatKeysMissing  = problem{409, "chat_keys_missing"}
	chatClosed       = problem{409, "chat_closed"}
	chatFull         = problem{409, "chat_full"}
)

type chatMessage struct {
	Seq  int    `json:"seq"`
	Seat int    `json:"seat"`
	ID   string `json:"id"`
	Body string `json:"body"`
}

type chatPage struct {
	Room     string        `json:"room"`
	Seat     int           `json:"seat"`
	Keys     [2]string     `json:"keys"`
	Messages []chatMessage `json:"messages"`
	More     bool          `json:"more"`
}

type chatService struct {
	behindProxy        bool
	proxySocket        string
	rateMu             sync.Mutex
	readRate, postRate hostedRateWindow
	store              chatStore
}

func chatRoute(path string) (id, action string, ok bool) {
	rest, ok := strings.CutPrefix(path, "/v1/games/")
	if !ok {
		return "", "", false
	}
	id, suffix, ok := strings.Cut(rest, "/")
	return id, suffix, ok && (suffix == "chat" || suffix == "chat/key" || suffix == "chat/accept" || suffix == "chat/report")
}

func (s *server) handleChat(req *http.Request, player fingerprint, id, action string) (any, error) {
	post := req.Method == http.MethodPost
	read := req.Method == http.MethodGet && action == "chat"
	report := action == "chat/report"
	accept := action == "chat/accept"
	base, low, high, paired, valid := parseChatAddress(id)
	if (!read && !post) || !valid || (report || accept) && (s.play == nil || !paired) {
		return nil, notFound
	}

	// Seats are immutable after join. Hold the room lock only while authorizing.
	s.mu.Lock()
	if s.practice() {
		now := s.now().UnixMilli()
		// A broken expired file must not hide chat in another room.
		_ = s.expirePracticeRooms(now)
		if s.rooms[base].practiceExpired(now) {
			s.mu.Unlock()
			return nil, notFound
		}
	}
	r, exists := s.rooms[base]
	seat := r.seat(player)
	s.mu.Unlock()
	if !exists || seat < 0 || r.Cancelled || s.play != nil && r.Invite == nil ||
		r.Step < 1 && (!report || r.status(s.now().UnixMilli()) != "waiting") {
		return nil, notFound
	}
	if r.Expanded == nil {
		if paired || r.Players[1] == (fingerprint{}) {
			return nil, notFound
		}
	} else {
		if s.hosted == nil || !paired || high >= r.seatCount() || (seat != low && seat != high) {
			return nil, notFound
		}
		seat = 0
		if r.Expanded.Seats[high].Player == player {
			seat = 1
		}
	}
	if err := s.chat.admit(req, player, s.now, post); err != nil {
		return nil, err
	}
	dir := filepath.Join(s.dir, "chat")
	if read {
		after, err := chatCursor(req)
		if err != nil {
			return nil, err
		}
		if r.Practice != nil && r.practiceExpired(s.now().UnixMilli()) {
			return nil, notFound
		}
		return s.chat.store.page(dir, id, seat, after, r.archived)
	}
	if req.URL.RawQuery != "" {
		return nil, badRequest
	}
	if req.ContentLength > chatHTTPBytes {
		return nil, chatPacketTooBig
	}
	body, err := io.ReadAll(http.MaxBytesReader(nil, req.Body, chatHTTPBytes))
	if err != nil {
		if _, tooLarge := err.(*http.MaxBytesError); tooLarge {
			return nil, chatPacketTooBig
		}
		return nil, badRequest
	}
	if r.Practice != nil && r.practiceExpired(s.now().UnixMilli()) {
		return nil, notFound
	}
	if accept {
		var input struct {
			Version int `json:"version"`
		}
		if !decode(body, &input) || input.Version != playRulesVersion {
			return nil, badRequest
		}
		return struct{}{}, s.play.accept(player, s.now())
	}
	if report {
		other := high
		if seat == 1 {
			other = low
		}
		return struct{}{}, s.reportPlayChat(req, r, dir, id, seat, player, r.Expanded.Seats[other].Player, body)
	}
	if action == "chat/key" {
		in, err := chatFields(body, "key")
		if err != nil {
			return nil, err
		}
		if err = chatPacket(in["key"], chatKeyBytes); err != nil {
			return nil, err
		}
		return struct{}{}, s.chat.store.setKey(dir, id, seat, in["key"], r.Save.Finished, r.archived)
	}
	in, err := chatFields(body, "id", "body")
	if err != nil || !chatMessageID.MatchString(in["id"]) {
		return nil, badRequest
	}
	if err = chatPacket(in["body"], chatBodyBytes); err != nil {
		return nil, err
	}
	if s.play != nil {
		if err := s.play.allowSend(player, s.now()); err != nil {
			return nil, err
		}
	}
	msg := chatMessage{Seat: seat, ID: in["id"], Body: in["body"]}
	seq, err := s.chat.store.append(dir, id, msg, r.Save.Finished, r.archived)
	return map[string]int{"seq": seq}, err
}

func validPlayReport(seq int, text string) bool {
	if seq == 0 {
		return text == ""
	}
	return seq > 0 && seq <= 2*chatSeatMessages && len(text) <= 950 && strings.TrimSpace(text) != ""
}

func (s *server) reportPlayChat(req *http.Request, r room, dir, id string, seat int, reporter, target fingerprint, body []byte) error {
	address, err := s.hosted.clientAddr(req)
	if err != nil {
		return err
	}
	now := s.now()
	if err := s.play.admitReport(now, reporter, address); err != nil {
		return err
	}
	var input struct {
		Seq  *int   `json:"seq"`
		Text string `json:"text"`
	}
	if !utf8.Valid(body) || !decode(body, &input) || input.Seq == nil || !validPlayReport(*input.Seq, input.Text) {
		return badRequest
	}
	if *input.Seq > 0 {
		page, err := s.chat.store.page(dir, id, seat, uint64(*input.Seq-1), r.archived)
		if err != nil {
			return err
		}
		if page.Keys[0] == "" || page.Keys[1] == "" || len(page.Messages) == 0 ||
			page.Messages[0].Seq != *input.Seq || page.Messages[0].Seat != 1-seat {
			return notFound
		}
	}
	return s.play.report(now, id, reporter, target, *input.Seq, input.Text)
}

func (c *chatService) admit(req *http.Request, player fingerprint, clock func() time.Time, post bool) error {
	peer := hostedAccess{behindProxy: c.behindProxy, proxySocket: c.proxySocket}
	addr, err := peer.clientAddr(req)
	if err != nil {
		return err
	}
	c.rateMu.Lock()
	defer c.rateMu.Unlock()
	now := clock()
	if post {
		return c.postRate.admit(now, player, addr, 30, 120, 600, time.Minute)
	}
	return c.readRate.admit(now, player, addr, 90, 360, 2400, time.Minute)
}

func chatCursor(req *http.Request) (uint64, error) {
	if req.ContentLength != 0 {
		return 0, badRequest
	}
	q, err := url.ParseQuery(req.URL.RawQuery)
	if err != nil {
		return 0, badRequest
	}
	if len(q) == 0 {
		return 0, nil
	}
	if len(q) != 1 || len(q["after"]) != 1 {
		return 0, badRequest
	}
	cursor, err := strconv.ParseUint(q["after"][0], 10, 63)
	if err != nil {
		return 0, badRequest
	}
	return cursor, nil
}

func chatFields(body []byte, fields ...string) (map[string]string, error) {
	d := json.NewDecoder(bytes.NewReader(body))
	if start, err := d.Token(); err != nil || start != json.Delim('{') {
		return nil, badRequest
	}
	out := make(map[string]string, len(fields))
	for d.More() {
		key, err := d.Token()
		name, ok := key.(string)
		if err != nil || !ok || !slices.Contains(fields, name) {
			return nil, badRequest
		}
		if _, duplicate := out[name]; duplicate {
			return nil, badRequest
		}
		var value *string
		if err = d.Decode(&value); err != nil || value == nil {
			return nil, badRequest
		}
		out[name] = *value
	}
	if end, err := d.Token(); err != nil || end != json.Delim('}') || len(out) != len(fields) || d.Decode(new(any)) != io.EOF {
		return nil, badRequest
	}
	return out, nil
}

func chatPacket(encoded string, maxBytes int) error {
	if len(encoded) > base64.StdEncoding.EncodedLen(maxBytes) {
		return chatPacketTooBig
	}
	packet, err := base64.StdEncoding.Strict().DecodeString(encoded)
	if err != nil || len(packet) == 0 || base64.StdEncoding.EncodeToString(packet) != encoded {
		return badRequest
	}
	if len(packet) > maxBytes {
		return chatPacketTooBig
	}
	return nil
}
