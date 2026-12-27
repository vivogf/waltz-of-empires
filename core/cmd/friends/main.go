// Command friends serves private and hosted games joined by invitation.
package main

import (
	"bytes"
	"crypto/sha256"
	"crypto/tls"
	"encoding/hex"
	"encoding/json"
	"flag"
	"io"
	"log"
	"net/http"
	"os"
	"regexp"
	"sort"
	"strings"
	"time"
)

type problem struct {
	status int
	code   string
}

func (p problem) Error() string { return p.code }

var (
	badRequest       = problem{400, "bad_request"}
	unauthorized     = problem{401, "unauthorized"}
	forbidden        = problem{403, "create_disabled"}
	rateLimited      = problem{429, "rate_limited"}
	waitingRoomLimit = problem{429, "waiting_room_limit"}
	notFound         = problem{404, "not_found"}
	conflict         = problem{409, "conflict"}
	invalidOrders    = problem{422, "invalid_orders"}
	requestID        = regexp.MustCompile(`(?i)^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`)
)

func decode(b []byte, v any) bool {
	d := json.NewDecoder(bytes.NewReader(b))
	d.DisallowUnknownFields()
	return d.Decode(v) == nil && d.Decode(new(any)) == io.EOF
}

func (s *server) ServeHTTP(w http.ResponseWriter, req *http.Request) {
	v, err := s.handle(req)
	writeReply(w, v, err)
}

func writeReply(w http.ResponseWriter, v any, err error) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	if err != nil {
		p, ok := err.(problem)
		if !ok {
			p = problem{500, "internal"}
		}
		w.WriteHeader(p.status)
		v = map[string]string{"error": p.code}
	}
	json.NewEncoder(w).Encode(v)
}

func (s *server) handle(req *http.Request) (any, error) {
	auth := req.Header.Values("Authorization")
	if len(auth) != 1 {
		return nil, unauthorized
	}
	token, bearer := strings.CutPrefix(auth[0], "Bearer ")
	raw, err := hex.DecodeString(token)
	if !bearer || err != nil || len(raw) != 32 || token != strings.ToLower(token) {
		return nil, unauthorized
	}
	player := sha256.Sum256(raw)
	if id, action, ok := chatRoute(req.URL.Path); ok {
		return s.handleChat(req, player, id, action)
	}
	body, err := io.ReadAll(http.MaxBytesReader(nil, req.Body, 16<<10))
	if err != nil {
		return nil, badRequest
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	clock := s.now()
	now := clock.UnixMilli()
	cleanupErr := s.expirePracticeRooms(now)
	switch req.Method + " " + req.URL.Path {
	case "POST /v1/games":
		var in createInput
		if !decode(body, &in) || !requestID.MatchString(in.RequestID) || s.play != nil && !in.InviteOnly {
			return nil, badRequest
		}
		cfg, err := expandedConfig(in, s.hosted != nil)
		if err != nil {
			return nil, err
		}
		if err := s.practiceCreation(cfg, in.PracticeGuest, player); err != nil {
			return nil, err
		}
		if !s.hosted.canCreate(player) {
			return nil, forbidden
		}
		waiting := 0
		activePractice := false
		for _, r := range s.rooms {
			if r.owner() != player || r.practiceExpired(now) {
				continue
			}
			if r.RequestID == in.RequestID {
				if r.Expanded != nil && s.hosted == nil {
					return nil, notFound
				}
				if err := s.hosted.admitRoom(req, player, clock); err != nil {
					return nil, err
				}
				if !r.sameCreation(cfg) {
					return nil, createDiff
				}
				if err := s.expireRoom(r, now); err != nil {
					return nil, err
				}
				return s.rooms[r.ID].view(0, now)
			}
			status := r.status(now)
			if status == "waiting" {
				waiting++
			}
			activePractice = activePractice || r.Practice != nil && (status == "waiting" || status == "running")
		}
		if activePractice {
			return nil, roomLimit
		}
		if cleanupErr != nil {
			return nil, cleanupErr
		}
		if s.hosted != nil && waiting >= 2 {
			return nil, waitingRoomLimit
		}
		if err := s.hosted.admitCreate(req, player, clock); err != nil {
			return nil, err
		}
		return s.create(player, in.RequestID, now, cfg)
	case "POST /v1/preview":
		return s.preview(req, player, clock, body)
	case "POST /v1/join":
		if err := s.hosted.admitJoin(req, player, clock); err != nil {
			return nil, err
		}
		var in struct {
			Code   string          `json:"code"`
			Nation json.RawMessage `json:"nation"`
			// Sent by clients that hold the whole invitation. Earlier ones cannot join these rooms.
			InviteOnly bool `json:"inviteOnly"`
		}
		if !decode(body, &in) || in.Code == "" {
			return nil, badRequest
		}
		nation := ""
		if in.Nation != nil && (s.hosted == nil || json.Unmarshal(in.Nation, &nation) != nil || nation == "") {
			return nil, badRequest
		}
		return s.join(player, normalizeCode(in.Code), now, nation, in.InviteOnly)
	case "GET /v1/games":
		if err := s.hosted.admitRoom(req, player, clock); err != nil {
			return nil, err
		}
		list := []snapshot{}
		for _, r := range s.rooms {
			if r.Cancelled || r.Expanded != nil && s.hosted == nil || r.practiceExpired(now) {
				continue
			}
			if i := r.seat(player); i >= 0 {
				if err := s.expireRoom(r, now); err != nil {
					return nil, err
				}
				v, err := s.rooms[r.ID].view(i, now)
				if err != nil {
					return nil, err
				}
				list = append(list, v)
			}
		}
		sort.Slice(list, func(i, j int) bool { return list[i].ID < list[j].ID })
		if s.hosted != nil {
			capabilities := map[string]any{"games": list, "canCreate": s.hosted.canCreate(player), "canChat": true, "canExpand": true, "canInvite": true}
			if s.play != nil {
				capabilities["canModerate"] = true
				capabilities["chatRulesVersion"] = playRulesVersion
				capabilities["chatRulesAccepted"] = s.play.accepted(player, clock)
			}
			return capabilities, nil
		}
		return map[string][]snapshot{"games": list}, nil
	}
	path, ok := strings.CutPrefix(req.URL.Path, "/v1/games/")
	if ok && s.practice() {
		id, _, _ := strings.Cut(path, "/")
		if s.rooms[id].practiceExpired(now) {
			return nil, notFound
		}
	}
	if id, control := strings.CutSuffix(path, "/control"); ok && control {
		if req.Method != "POST" || s.hosted == nil {
			return nil, notFound
		}
		if err := s.hosted.admitRoom(req, player, clock); err != nil {
			return nil, err
		}
		return s.control(player, id, body, now)
	}
	if id, start := strings.CutSuffix(path, "/start"); ok && start {
		if req.Method != "POST" || s.hosted == nil {
			return nil, notFound
		}
		if err := s.hosted.admitRoom(req, player, clock); err != nil {
			return nil, err
		}
		return s.start(player, id, body, now)
	}
	id, orders := strings.CutSuffix(path, "/orders")
	var cancel bool
	if !orders {
		id, cancel = strings.CutSuffix(path, "/cancel")
	}
	if cancel {
		if !ok || req.Method != "POST" {
			return nil, notFound
		}
		if err := s.hosted.admitRoom(req, player, clock); err != nil {
			return nil, err
		}
		return s.cancel(player, id, body, now)
	}
	r, exists := s.rooms[id]
	i := r.seat(player)
	if !ok || !exists || i < 0 || r.Expanded != nil && s.hosted == nil {
		return nil, notFound
	}
	if err := s.hosted.admitRoom(req, player, clock); err != nil {
		return nil, err
	}
	if err := s.expireRoom(r, now); err != nil {
		return nil, err
	}
	r = s.rooms[id]
	if orders && req.Method == "POST" {
		var in submission
		if !decode(body, &in) || in.Orders == nil || in.Step < 1 {
			return nil, badRequest
		}
		if err = r.submit(i, in, now); err != nil {
			return nil, err
		}
		if r.receipt(i) != s.rooms[id].receipt(i) {
			if err = s.commit(r); err != nil {
				return nil, err
			}
		}
	} else if orders || req.Method != "GET" {
		return nil, notFound
	}
	return r.view(i, now)
}

func (s *server) tick() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.expire(s.now().UnixMilli())
}

func main() {
	dir := flag.String("data", "", "private directory for room snapshots (required)")
	bind := flag.String("bind", "127.0.0.1", "numeric IP address to bind (non-loopback requires HTTPS)")
	port := flag.Int("port", 18765, "listen port")
	phase := flag.Duration("phase", 24*time.Hour, "duration of a human phase")
	invite := flag.Duration("invite", 24*time.Hour, "lifetime of an unused invitation")
	cert := flag.String("tls-cert", "", "TLS certificate file (required outside loopback)")
	key := flag.String("tls-key", "", "TLS private key file (required outside loopback)")
	access := flag.String("access-file", "", "private file with the 64-character group access token")
	proxy := flag.Bool("behind-proxy", false, "trust HTTPS forwarding on loopback or a private Unix socket")
	proxySocket := flag.String("proxy-socket", "", "absolute Unix socket path for the local HTTPS proxy (requires -hosted and -behind-proxy)")
	hosted := flag.Bool("hosted", false, "allow invitation-code guests over HTTPS")
	play := flag.Bool("play", false, "require closed invitations and moderation in a separate hosted data directory")
	practice := flag.Bool("practice", false, "serve short practice games in a separate Play data directory")
	moderate := flag.String("moderate", "", "offline Play moderation command: list, dismiss, block, unblock")
	target := flag.String("target", "", "report ID for dismiss/block or installation fingerprint for unblock")
	createMode := flag.String("hosted-create", "allowlist", "allow hosted room creation by allowlist or any")
	owners := flag.String("owners-file", "", "private file of installation fingerprints for hosted allowlist")
	flag.Parse()
	if *practice && !validPracticeOptions(*play, *hosted, *proxy, *createMode, *proxySocket) {
		log.Fatal("-practice requires -play -hosted -hosted-create=any -behind-proxy -proxy-socket")
	}
	if *moderate != "" {
		if !*play {
			log.Fatal("moderation commands require -play")
		}
		moderation, err := openPlayModerationMode(*dir, time.Now(), false, *practice)
		if err == nil {
			defer moderation.close()
			err = moderation.operate(*moderate, *target, time.Now(), os.Stdout)
		}
		if err != nil {
			log.Fatal(err)
		}
		return
	}
	if *target != "" || *play && !*hosted {
		log.Fatal("-target requires -moderate, and Play serving requires -hosted")
	}
	set := make(map[string]bool)
	flag.Visit(func(f *flag.Flag) { set[f.Name] = true })
	cfg, err := newTransport(transportOptions{
		bind: *bind, port: *port, certFile: *cert, keyFile: *key, accessFile: *access,
		proxy: *proxy, hosted: *hosted, proxySocket: *proxySocket,
		bindSet: set["bind"], portSet: set["port"],
	})
	if err != nil {
		log.Fatal(err)
	}
	var moderation *playModeration
	if *play {
		moderation, err = openPlayModerationMode(*dir, time.Now(), true, *practice)
		if err != nil {
			log.Fatal(err)
		}
		defer moderation.close()
	}
	s, err := openRoomStoreMode(*dir, *phase, *invite, *hosted, moderation)
	if err != nil {
		log.Fatal(err)
	}
	s.chat.behindProxy, s.chat.proxySocket = cfg.proxy, cfg.proxySocket
	if *hosted {
		if *invite > 24*time.Hour {
			log.Fatal("hosted invitations may last at most 24h")
		}
		s.hosted, err = newHostedAccess(*createMode, *owners, *proxy)
		if err != nil {
			log.Fatal(err)
		}
		s.hosted.proxySocket = cfg.proxySocket
	} else if *owners != "" || *createMode != "allowlist" {
		log.Fatal("hosted creation options require -hosted")
	}
	srv := &http.Server{Addr: cfg.listenAddr(), Handler: withLocalHealth(cfg.wrap(s)),
		ErrorLog:    log.New(io.Discard, "", 0),
		ReadTimeout: 5 * time.Second, WriteTimeout: 15 * time.Second, IdleTimeout: 30 * time.Second, MaxHeaderBytes: 8192,
		TLSConfig: &tls.Config{MinVersion: tls.VersionTLS12}}
	go func() {
		t := time.NewTicker(250 * time.Millisecond)
		for range t.C {
			if s.tick() != nil {
				log.Print("cannot persist deadline; retrying")
			}
		}
	}()
	if moderation != nil {
		go func() {
			t := time.NewTicker(time.Hour)
			for now := range t.C {
				if moderation.cleanup(now) != nil {
					log.Print("cannot expire Play moderation records")
				}
			}
		}()
	}
	if cfg.proxySocket != "" {
		listener, err := listenProxySocket(cfg.proxySocket)
		if err != nil {
			log.Fatal(err)
		}
		log.Print("Friends starting with local HTTPS proxy socket")
		log.Fatal(srv.Serve(listener))
	}
	if cfg.useTLS {
		log.Print("Friends starting with HTTPS")
		log.Fatal(srv.ListenAndServeTLS(cfg.certFile, cfg.keyFile))
	}
	log.Print("Friends starting with local HTTP")
	log.Fatal(srv.ListenAndServe())
}
