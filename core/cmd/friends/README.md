# Friends server

## Separate Play server

Start the Play server with `-hosted -play` and a new private `-data` directory. Keep
`-play` on subsequent starts. The ordinary server uses a separate data directory.
Play accepts only closed invitation rooms. Existing members can return after a restart.
Use a dedicated `/waltz-play` HTTPS route with access logging disabled. Strip the
path prefix before forwarding to the Play backend. If you use `-proxy-socket`,
put the socket in a private directory separate from `-data`.

`GET /v1/games` advertises `canModerate` and the current `chatRulesVersion` in Play
mode. `chatRulesAccepted` tells the client whether this installation accepted that
revision. The player must accept the rules before sending chat text. The client
posts `{"version":1}` to `/v1/games/{pair}/chat/accept` after the player agrees.
Chat reads and key publication work before acceptance. A blocked sender can still
read chat and play. Clients stop retrying a send that returns `chat_blocked`.

An invited player can report another member through `POST /v1/games/{pair}/chat/report`.
Use `{"seq":0}` to report the player. To report one received message, send its `seq`
and up to 950 UTF-8 bytes of `text` after the reporter confirms sharing that text.
The server checks the pair, message number and sender. The reported text is an
unverified copy from the reporter. Reports expire after 30 days with hourly cleanup.
The private `moderation/state.json` file holds the queue. Keep it out of logs and
retain it in backups only for the same period.

Stop the Play server before operating the queue. Play uses one writer lock for
the server and these commands. Run the commands locally as the service user with
the same `-data`. `list` shows report details without message text. To read one
selected report, filter the private file by its ID in a local terminal. Avoid
redirecting the output to a log.

```sh
friends -play -data "$STORE" -moderate list
jq -c --arg id "$REPORT_ID" '.reports[] | select(.id == $id)' "$STORE/moderation/state.json"
friends -play -data "$STORE" -moderate dismiss -target "$REPORT_ID"
friends -play -data "$STORE" -moderate block -target "$REPORT_ID"
friends -play -data "$STORE" -moderate unblock -target "$INSTALLATION_FINGERPRINT"
```

`block` stops posts from the reported installation across Play rooms. Dismiss the
report separately when review is complete. Restart the service with `-hosted -play`.

The server hosts code-only invitations. The private mode runs two-player Classical with five bots.
Hosted mode supports the 12 online scenarios, including the two Classical duels. Build from
`core/` with Go 1.27.

```sh
go test -race ./cmd/friends
mkdir -p ./bin
go build -o ./bin/friends ./cmd/friends
```

## Practice service

Run practice as a separate Play process behind its own HTTPS route and private Unix
socket. Use a new private data directory on first start. Practice and ordinary
Play refuse each other's stores. The proxy must strip the practice prefix, set
the trusted forwarding headers and exclude the route from access logs.

```sh
friends -practice -play -hosted -hosted-create=any -behind-proxy \
  -proxy-socket "$PRACTICE_SOCKET" -data "$PRACTICE_STORE"
```

Practice uses the Play API. Create a closed Classical table with England and a
five-minute turn. Include `practiceGuest` in `POST /v1/games` as the 64-character
lowercase SHA-256 fingerprint of the separate guest installation. The guest must
authenticate with its own installation key and join France with the invitation
code. A retry in the same room must use the same guest. Other installations
cannot preview or join the table. England keeps the host role. Ordinary modes
reject the extra field.

One host installation can have one waiting or running practice room. The existing
hosted room capacity and request limits still apply. Practice rooms and their chat
files expire 30 minutes after creation, even while paused. The server removes them
without archiving on startup, during the timer and on access. If removal fails
while serving, the expired room stays inaccessible and new creates fail. Active
rooms and their chat continue. Keep the separate
practice moderation queue under the Play retention rules above. For offline
moderation, stop the practice process and use the same mode and data arguments
with `-moderate`.

## Hosted invitations behind Caddy

Use `-hosted-create=any` for open creation. Each installation can create rooms subject to
the limits below. New invitation rooms close at start. Legacy expanded invitations stay open while a living bot power is available.
The legacy two-player game uses a single-use code. To restrict creation to approved installations,
use the owners file in the example below.
Keep one Friends process per private room directory. Use a separate directory for hosted rooms.

```sh
umask 077
mkdir -p "$FRIENDS_HOME/rooms"
touch "$FRIENDS_HOME/owners"
./bin/friends -hosted -behind-proxy -port 18766 \
  -data "$FRIENDS_HOME/rooms" -owners-file "$FRIENDS_HOME/owners"
```

A host can copy the fingerprint from Friends server settings. Add one lowercase 64-character
fingerprint per line to the private owners file and restart the service. A fingerprint is the hash
of the app's installation key. A new installation must be approved again. An empty file lets
existing guests resume their seats and prevents room creation. To allow all installations to
create rooms, use `-hosted-create=any` without the owners file. Guest code redemption still applies.

Set up the public site with an Android-trusted HTTPS certificate. Keep the upstream listener on
loopback. In the Caddy site block, send only the Friends API path to the Go process. Set the
protocol and client IP from the receiving connection. Avoid inherited or incoming values for
these headers. Keep Friends traffic out of proxy access logs. [Caddy reverse proxy](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy) · [Caddy placeholders](https://caddyserver.com/docs/caddyfile/concepts#placeholders) · [Caddy log exclusion](https://caddyserver.com/docs/caddyfile/directives/log_skip).

```caddyfile
log_skip /waltz/v1/*
handle /waltz/v1/* {
    uri strip_prefix /waltz
    reverse_proxy localhost:18766 {
        header_up X-Forwarded-Proto {scheme}
        header_up X-Waltz-Client-IP {remote_host}
    }
}
```

Check the local upstream with `curl -4 --silent --output /dev/null --write-out '%{http_code}\n' http://localhost:18766/healthz`.
A healthy listener returns 204 with an empty body. Keep this path outside the proxy route.
The Friends responses carry `Cache-Control: no-store`.

Waiting invitations expire after at most 24 hours. A host may have two waiting invitations. The
following limits apply before the server resolves overdue games. Counters live in memory and
reset on restart. Client addresses are used for these counters.

| Action | Per installation | Per address | Entire server |
| --- | ---: | ---: | ---: |
| Create new room per hour | 4 | 8 | 24 |
| Preview or attempt to join per minute | 8 | 16 | 120 |
| Read or act in a room per minute | 90 | 360 | 5000 |

## Private host

Use a host and firewall that allow both friends to reach the same HTTPS address. Supply a TLS full chain that Android trusts and that matches the DNS name the friends enter. Run the server under an unprivileged account. Keep the rooms, TLS key and group key in private storage outside the checkout.

```sh
umask 077
mkdir -p "$FRIENDS_HOME/rooms"
# Run this once before launch. Keep the same file for restarts.
openssl rand -hex 32 > "$FRIENDS_HOME/group-key"
./bin/friends -data "$FRIENDS_HOME/rooms" -bind "$FRIENDS_BIND_IP" -port 8443 \
  -tls-cert "$FRIENDS_HOME/fullchain.pem" -tls-key "$FRIENDS_HOME/tls-key.pem" \
  -access-file "$FRIENDS_HOME/group-key"
```

Set `FRIENDS_HOME` to a private absolute directory and `FRIENDS_BIND_IP` to the server's private IP address. Both players enter `https://<server-name>:8443` and the same group key in [Friends settings](../../../docs/friends-android.md). The access file accepts one 64-character lowercase hex key and an optional final newline. Rotate it by replacing the file and restarting the process. Both players update the key on the same address to keep their seats. Restart after renewing the TLS certificate.

Serve a single private group. The group key allows room creation and code redemption. A separate per-server player key protects each seat. Keep one process per data directory. Keep headers and bodies out of logs. The room files contain seat hashes, unused invites, private orders, board state and history. Set a retention period and remove old files while the server is stopped. The server runs deadlines while clients are offline.

## Local USB test

`./bin/friends -data <private-directory>` listens on the IPv4 loopback interface at port 18765 over HTTP for trusted local clients. `-phase` and `-invite` default to `24h`, minimum `1s`. To test a short deadline, start with `-phase 20s` and create a new room. The phase length is saved with each room. After downtime, the server resolves an overdue phase once and gives the next one a full period.

## HTTP contract

Private HTTPS requests require `X-Waltz-Access: <group key>`. Hosted HTTPS uses invitation codes. All game requests require `Authorization: Bearer <64 lowercase hex>` (32 random bytes, generated once per app installation and address). Send the player's order list and its step number.

- `POST /v1/games` with `{"requestId":"<UUID>"}` creates a room as France. Retry with the same ID to recover it.
- `POST /v1/join` with `{"code":"<invitation>"}` claims Germany and starts the clock. Each code has one seat.
- `GET /v1/games` returns `{"games":[...]}` for this player's key. In hosted mode it also returns `canCreate` for this installation. Use the list to recover from a lost response.
- `GET /v1/games/{id}` opens the room. Only the creator sees the pending invite. Each player sees their accepted orders and the other player's ready status.
- `POST /v1/games/{id}/cancel` with `{}` revokes a waiting or expired invitation. Only its creator can cancel. A joined game returns 409. Retrying a successful cancellation returns the same result, including after a restart. Cancelled invitations disappear from the list and remain readable by their creator.
- `POST /v1/games/{id}/orders` with `{"step":1,"orders":[["par","Move","bur"]]}` locks the set. An empty list applies the default orders. Retry the same payload after a disconnect. The latest receipt per seat makes this retry idempotent.

The successful room response is a `snapshot` in [room.go](room.go). Status is `waiting`, `expired`, `cancelled`, `running` or `finished`. Times are Unix milliseconds, zero if inactive. `last` contains the shared replay of the latest resolved step. A step can include bot-only phases up to the next human decision or game end. Use `state.human` and `legal` to show the board. Poll for the server's next step.

Responses use 400 for malformed requests, 401 for missing or rejected credentials, 403 if the installation cannot create rooms, 404 for unavailable games or invitations, 409 for conflicts, 422 for invalid orders, 429 for limits, 500 for an internal failure.

## Invitation rooms

Hosted lists expose `canInvite`. Include `inviteOnly: true` in the expanded create body below.
A preview returns `roomId` and `inviteOnly`. Seat order is stable. Joining leaves the room waiting.
The current host starts with at least two people. This revokes the invitation and assigns the
remaining powers to server bots. Use the existing seat identity to reopen the game.

Snapshots include `table` with the host nation, permanent computer powers, active people,
temporary bots, queued returns, votes, pause reason and the caller's consecutive misses and limit.
Only an actionable Movement deadline counts. Confirming hold resets the count. After three misses
on 1 or 5 minutes, or two on 60, 720 or 1440 minutes, a bot plays for the missing seat.
When the last player reaches the limit, the server freezes the step and clears the deadline.
Paused rooms still count toward the open room cap.

POST `/v1/games/{id}/control` with the current `step`, an `action` and a `nation` for host transfer.
Use `host` before start. During play use `delegate`, `return` (next phase), `pause`, `draw` or `reject`.
A vote needs all active human powers and expires on phase change. Use `resume` to restart with a
full timer. After all human powers are eliminated, `watch` advances one phase on demand.
Back up the store before upgrading. Older servers do not implement these room rules.

## Expanded hosted lobbies

`GET /v1/games` includes `canExpand: true` in hosted mode. The legacy create body with
only `requestId` still opens a Classical two-player game with a single-use code.
Expanded creation requires `variant`, `nation`, and `phaseMinutes` together. Choose one
of the 13 maps in the picker, a nation on that map, and 1, 5, 60, 720 or 1440 minutes.
Retry the same create body to recover the same room. A changed body for the same
creation ID returns 409 `create_conflict`.

```json
{"requestId":"eaa07a99-a814-4447-8276-000000000001","variant":"classical","nation":"France","phaseMinutes":60}
```

Post `{"code":"ABCD2345"}` to `/v1/preview` for lobby metadata. Both preview and join
use the existing join request limit. Preview returns 404 for a code that is unknown,
expired, cancelled, or has no open seats. A valid code returns metadata without the
board and order state.

```json
{
  "variant": "classical",
  "phaseMinutes": 60,
  "status": "waiting",
  "available": ["Austria", "England", "Germany", "Italy", "Russia", "Turkey"],
  "people": ["France"]
}
```

Post `{"code":"ABCD2345","nation":"Germany"}` to `/v1/join`. Without `inviteOnly`, the first guest starts the
game. The host can also start alone by posting `{}` to `/v1/games/{id}/start`. An expired
invitation cannot be started. A retry of a successful start returns the room's current state.
In that legacy mode the same code admits different installations into living unclaimed bot nations.
Each installation can take one seat. Repeating the same code and nation recovers that seat.
The server returns 409 `nation_unavailable` when a different nation is chosen by a seated
player or the selected nation is unavailable. Preview a legacy room with the same endpoint.
Its available seat is Germany and its `phaseMinutes` is 0. Legacy join accepts a body with just
`code`.

An expanded snapshot includes `phaseMinutes`, `people`, `confirmed`, `available`, and
`inviteCode`. The zero-based index in `people` is the permanent seat, in arrival order.
`confirmed` lists ready human nations, including humans without a decision in the current
phase. `ready` is the caller's status. `opponentReady` means all other humans are ready.
The board includes only the caller's pending orders. Current orders become public to
participants in the adjudicated report. `inviteCode` is present as a nonempty string while
the code is open and there are unclaimed living nations. `code` is only shown while waiting.

The server waits for all humans with legal choices or until the deadline. Empty phases
advance automatically. At a deadline, the judge applies default orders to humans who
have not confirmed. Legacy rooms use bot orders only for unclaimed nations. Joining an open seat preserves
the remaining decision time. If only bots had choices and a newly joined human can give
orders in the current automatic phase, the server opens a full decision period for that player.

Hosted creation permits up to 16 waiting or running rooms and 64 live room files. The server
reserves up to 1 MiB for each open room within a 24 MiB room storage budget. Automatic
resolution runs at most eight phases per room transition. The timer deals with at most two
due rooms per tick. Room files are 0600. Keep one process per private data directory.

When a room would exceed the live storage budget, the server first archives the oldest
cancelled or expired invitations. It keeps each in live storage for at least one hour after
cancellation or expiry so a recent creation retry can recover its receipt. It archives
completed games only when they have spent at least seven days in the lobby. It leaves waiting
and running games in live storage. A new room returns 409 `hosted_room_capacity` while no
eligible archive can free enough space.

Archived games and their chat files move into private `-data/archive/{id}/` directories.
Archives remain on disk and the server skips their game states at startup. An interrupted chat
move can finish on the next hosted startup. Keep the archive in private backups and move
older archives to private storage while the process is stopped when the volume needs space.

## Private chat API

Chat is available over HTTPS to each pair of seated humans. It uses the same bearer and, in
private mode, the same group authorization as the game. Hosted `GET /v1/games` advertises
`canChat: true`. A finished game still serves history and confirms exact retries. USB HTTP
serves games. All chat responses are uncached JSON. In an expanded room, all three chat paths use
`{id}_{low}_{high}` in place of `{id}`. Read the canonical decimal indices `low < high`
from the snapshot's `people` array. Only the two players in the pair can access its
public bundles and envelopes. The chat's relative seat 0 is `low`, and seat 1 is
`high`. The response's `room` and the private filename both use the full paired ID.
The bare ID remains the chat address for legacy games.

The clients validate public bundles, use [Tink hybrid encryption](https://developers.google.com/tink/hybrid)
and check [signatures](https://developers.google.com/tink/digital-signature). Legacy clients
must compare their 12 digits over an independent trusted channel. In invitation rooms, the client
sends only the lookup code to the game server. It uses the shared invitation secret to authenticate
each published key bundle for its pair and seat. Group messages use one encrypted copy per peer.
The client text limit for these rooms is 950 UTF-8 bytes. See the
[privacy policy](../../../PRIVACY.md#private-chat) for limitations. The server stores public
bundles and opaque envelopes plus room, seat, UUID, and sequence metadata. A packet must be
canonical RFC 4648 standard Base64, with padding when required. JSON POST bodies have exactly the
specified fields. Examples below use synthetic bytes that illustrate the API shape.

`POST /v1/games/11111111111111111111111111111111/chat/key` installs the current seat's immutable public bundle.

```json
{"key":"AAEC/w=="}
```

Success and an exact retry return HTTP 200 with `{}`.

`POST /v1/games/11111111111111111111111111111111/chat` sends an envelope once both keys are installed.
The client generates a canonical lowercase UUIDv4. The server supplies the sender's seat.

```json
{"id":"eaa07a99-a814-4447-8276-000000000001","body":"AQD//w=="}
```

Success returns HTTP 200. Sequences start at 1 and increase across both seats.

```json
{"seq":1}
```

Persist the exact UUID and envelope until receipt. A retry with the same UUID and envelope
from the same seat returns the original sequence, including after restart. Preserve unsent
text on conflict or capacity errors. Keep the pending UUID and envelope through network
errors, rate limits, and server errors. Put the original text into a new send only after an
explicit user decision.

`GET /v1/games/11111111111111111111111111111111/chat?after=0` returns the seat actually authorized
by the bearer. Keys are indexed by seat, with `""` for a missing key. Each page has at most 30
messages in increasing sequence order. Advance the exclusive `after` cursor to the last
processed sequence. `more: true` means another page is available. An empty page returns
`messages: []` and `more: false`. Omitted `after` defaults to 0.

```json
{
  "room": "11111111111111111111111111111111",
  "seat": 1,
  "keys": ["AAEC/w==", "//79AA=="],
  "messages": [
    {"seq": 1, "seat": 0, "id": "eaa07a99-a814-4447-8276-000000000001", "body": "AQD//w=="}
  ],
  "more": false
}
```

Error bodies have the form `{"error":"chat_keys_missing"}`.

| HTTP | Error | When |
| --- | --- | --- |
| 400 | `bad_request` | Invalid query, JSON, UUID, Base64 or proxy client address |
| 401 | `unauthorized` | Missing or invalid credentials or HTTPS forwarding |
| 404 | `not_found` | Unavailable chat, unknown room, unsupported method or seat not authorized |
| 409 | `chat_key_conflict` | The registered public bundle for this seat differs |
| 409 | `chat_id_conflict` | The same seat already used this UUID for a different envelope |
| 409 | `chat_keys_missing` | At least one seat still needs a public bundle |
| 409 | `chat_closed` | The game ended before this new write |
| 409 | `chat_full` | A room or seat reached its storage limit |
| 413 | `chat_packet_too_large` | The request or decoded packet exceeds its size limit |
| 429 | `rate_limited` | Chat request rate reached a limit |
| 500 | `internal` | Chat storage or processing failed |
| 507 | `chat_capacity` | The server's chat storage quota is exhausted |

POST bodies can be up to 6 KiB. A decoded public bundle can be up to 2 KiB, an envelope up
to 4 KiB. Each seat can store 128 messages and up to 192 KiB of Base64 message bodies.
Admitted requests count toward separate chat limits, including retries and errors. Counters
use fixed minute windows and reset on restart.

| Chat requests per minute | Per installation | Per address | Entire server |
| --- | ---: | ---: | ---: |
| GET | 90 | 360 | 2400 |
| POST | 30 | 120 | 600 |

Chat files use mode 0600 under the mode-0700 `chat/` subdirectory of `-data`. The server permits
up to 255 permanent files and 512 KiB per file. The 64 MiB total includes temporary replacements.
Chat survives restarts. Keep the chat file with its game snapshot when backing up or removing an
old room. A stopped process lets the operator remove abandoned `.chat-*` temporary files after a
crash. The server keeps history until the operator removes it. Keep one process per data directory
and apply the same private storage and logging rules as for game snapshots.
