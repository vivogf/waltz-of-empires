package main

import (
	"fmt"
	"slices"
	"testing"
	"time"
)

// edgeExpireMissed submits confirmed empty orders for Germany and Austria,
// then advances time to the deadline so only France (x.a) misses that
// Movement turn. It returns the snapshot produced by expiry.
func edgeExpireMissed(t *testing.T, x *table, path string, v snapshot) snapshot {
	t.Helper()
	for n := 0; n < 4 && v.State.Phase.Type != "Movement"; n++ {
		before := v.Table.Missed
		x.now = time.UnixMilli(v.Deadline)
		v = x.snap(t, x.a, path, "")
		if v.Table.Missed != before {
			t.Fatal("non-movement phase changed misses")
		}
	}
	if v.State.Phase.Type != "Movement" {
		t.Fatalf("expected Movement, got %q", v.State.Phase.Type)
	}
	x.snap(t, x.b, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step))
	x.snap(t, x.c, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step))
	x.now = time.UnixMilli(v.Deadline)
	return x.snap(t, x.a, path, "")
}

func edgeFranceBot(t *testing.T, x *table, path string, limit int) snapshot {
	t.Helper()
	v := x.snap(t, x.a, path+"/start", "{}")
	for n := 0; n < limit; n++ {
		v = edgeExpireMissed(t, x, path, v)
	}
	if v.Table == nil || !slices.Contains(v.Table.Bots, "France") || v.Table.Paused != "" {
		t.Fatalf("France was not substituted alone: %+v", v.Table)
	}
	return v
}

func TestInvitationEdgeStaggeredMissesSubstituteAtLimit(t *testing.T) {
	for _, tc := range []struct {
		minutes int
		limit   int
	}{{1, 3}, {5, 3}, {60, 2}, {1440, 2}} {
		t.Run(fmt.Sprint(tc.minutes), func(t *testing.T) {
			x, path, _ := privateTable(t, tc.minutes)
			v := x.snap(t, x.a, path+"/start", "{}")
			if v.Table.Limit != tc.limit {
				t.Fatalf("limit = %d, want %d", v.Table.Limit, tc.limit)
			}
			for n := 1; n <= tc.limit; n++ {
				v = edgeExpireMissed(t, x, path, v)
				if v.Table.Missed != n {
					t.Fatalf("miss %d: recorded %d misses", n, v.Table.Missed)
				}
				if n == 1 {
					// A single miss (and the substitution state) must
					// survive a restart unchanged.
					restartHosted(t, x)
					if again := x.snap(t, x.a, path, ""); again.Step != v.Step || again.Table.Missed != 1 || len(again.Table.Bots) != 0 {
						t.Fatal("missed-turn count did not survive restart")
					}
				}
				if n < tc.limit {
					if v.Table.Paused != "" || len(v.Table.Bots) != 0 || len(v.Table.Active) != 3 {
						t.Fatalf("miss %d substituted France early: %+v", n, v.Table)
					}
					continue
				}
				if v.Table.Paused != "" || len(v.Table.Bots) != 1 || v.Table.Bots[0] != "France" ||
					len(v.Table.Active) != 2 || !slices.Contains(v.Table.Active, "Germany") || !slices.Contains(v.Table.Active, "Austria") {
					t.Fatalf("miss %d did not substitute only France: %+v", n, v.Table)
				}
			}
			// The temporary bot is proxied: direct orders are refused...
			x.request(t, x.a, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step), 409)
			// ...and the substitution survives a restart.
			restartHosted(t, x)
			if again := x.snap(t, x.b, path, ""); again.Step != v.Step || again.Deadline != v.Deadline ||
				len(again.Table.Bots) != 1 || again.Table.Bots[0] != "France" {
				t.Fatal("bot substitution did not survive restart")
			}
		})
	}
}

func TestInvitationEdgeQueuedReturnSurvivesRestartAndClearsAtPhaseEnd(t *testing.T) {
	x, path, _ := privateTable(t, 60)
	v := edgeFranceBot(t, x, path, 2)

	// Queueing a return is idempotent while the seat stays a bot.
	v = command(t, x, x.a, path, v.Step, "return")
	v = command(t, x, x.a, path, v.Step, "return")
	if len(v.Table.Returning) != 1 || v.Table.Returning[0] != "France" || len(v.Table.Bots) != 1 {
		t.Fatalf("return was not queued exactly once: %+v", v.Table)
	}
	// Delegating a seat that is already a bot is a conflict.
	x.request(t, x.a, path+"/control", fmt.Sprintf(`{"action":"delegate","step":%d}`, v.Step), 409)

	restartHosted(t, x)
	if again := x.snap(t, x.a, path, ""); again.Step != v.Step || again.Deadline != v.Deadline ||
		len(again.Table.Returning) != 1 || len(again.Table.Bots) != 1 {
		t.Fatal("queued return did not survive restart")
	}
	// A queued return is not an immediate reclaim.
	x.request(t, x.a, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step), 409)

	step := v.Step
	// A retreat or adjustment may have no legal orders for one of the players.
	x.now = time.UnixMilli(v.Deadline)
	v = x.snap(t, x.a, path, "")
	if v.Step <= step {
		t.Fatal("phase did not resolve at its deadline")
	}
	v = x.snap(t, x.a, path, "")
	if len(v.Table.Bots) != 0 || len(v.Table.Returning) != 0 || v.Table.Missed != 0 ||
		len(v.Table.Active) != 3 || !slices.Contains(v.Table.Active, "France") {
		t.Fatalf("queued return did not reclaim the seat at phase end: %+v", v.Table)
	}
	// If only the returning player can act, confirmation advances the phase.
	step = v.Step
	v = x.snap(t, x.a, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step))
	if !v.Ready && v.Step <= step {
		t.Fatal("reclaimed player could not confirm orders")
	}
	restartHosted(t, x)
}

func TestInvitationEdgePendingPauseVoteRejectRestartAndNoClockStop(t *testing.T) {
	x, path, _ := privateTable(t, 60)
	v := x.snap(t, x.a, path+"/start", "{}")
	deadline, step := v.Deadline, v.Step

	v = command(t, x, x.a, path, step, "pause")
	if v.Table.Vote != "pause" || len(v.Table.Agreed) != 1 || v.Table.Agreed[0] != "France" ||
		v.Table.Paused != "" || v.Deadline != deadline {
		t.Fatalf("pending pause vote stopped the clock or was not recorded: %+v deadline %d", v.Table, v.Deadline)
	}
	restartHosted(t, x)
	if again := x.snap(t, x.b, path, ""); again.Table.Vote != "pause" || len(again.Table.Agreed) != 1 ||
		again.Deadline != deadline || again.Step != step {
		t.Fatal("pending pause vote did not survive restart")
	}
	// A competing vote is refused and leaves the pending vote intact.
	x.request(t, x.b, path+"/control", fmt.Sprintf(`{"action":"draw","step":%d}`, step), 409)
	if again := x.snap(t, x.c, path, ""); again.Table.Vote != "pause" || len(again.Table.Agreed) != 1 || again.Table.Agreed[0] != "France" {
		t.Fatal("failed competing vote mutated the pending vote")
	}
	// Rejecting clears the vote without pausing or moving the deadline.
	v = command(t, x, x.b, path, step, "reject")
	if v.Table.Vote != "" || len(v.Table.Agreed) != 0 || v.Table.Paused != "" || v.Deadline != deadline || v.Step != step {
		t.Fatalf("reject did not cleanly clear the vote: %+v", v.Table)
	}
	// A fresh vote can then reach unanimity and pause with no deadline.
	command(t, x, x.c, path, step, "pause")
	command(t, x, x.a, path, step, "pause")
	v = command(t, x, x.b, path, step, "pause")
	if v.Table.Paused != "vote" || v.Table.Vote != "" || len(v.Table.Agreed) != 0 || v.Deadline != 0 || v.Step != step {
		t.Fatalf("unanimous pause vote failed: %+v", v.Table)
	}
	restartHosted(t, x)
	if again := x.snap(t, x.b, path, ""); again.Table.Paused != "vote" || again.Deadline != 0 || again.Step != step {
		t.Fatal("vote pause did not survive restart")
	}
}

func TestInvitationEdgeVotePauseExcludesBotButBotCannotResume(t *testing.T) {
	x, path, _ := privateTable(t, 60)
	v := edgeFranceBot(t, x, path, 2)
	step := v.Step

	// A bot seat may neither vote nor resume a vote pause.
	x.request(t, x.a, path+"/control", fmt.Sprintf(`{"action":"pause","step":%d}`, step), 409)
	command(t, x, x.b, path, step, "pause")
	v = command(t, x, x.c, path, step, "pause")
	if v.Table.Paused != "vote" || v.Deadline != 0 || len(v.Table.Bots) != 1 {
		t.Fatalf("bot blocked a pause vote it should not count in: %+v", v.Table)
	}
	x.now = x.now.Add(72 * time.Hour)
	restartHosted(t, x)
	if again := x.snap(t, x.b, path, ""); again.Table.Paused != "vote" || again.Step != step || again.Deadline != 0 {
		t.Fatal("vote pause advanced or acquired a deadline while paused")
	}
	x.request(t, x.a, path+"/control", fmt.Sprintf(`{"action":"resume","step":%d}`, step), 409)
	if again := x.snap(t, x.b, path, ""); again.Table.Paused != "vote" || again.Step != step {
		t.Fatal("failed bot resume mutated the paused room")
	}
	v = command(t, x, x.c, path, step, "resume")
	if v.Table.Paused != "" || v.Deadline != x.now.Add(60*time.Minute).UnixMilli() || v.Step != step ||
		len(v.Table.Bots) != 1 || v.Table.Bots[0] != "France" || len(v.Table.Active) != 2 {
		t.Fatalf("resume by one human did not restart only the clock: %+v deadline %d", v.Table, v.Deadline)
	}
	restartHosted(t, x)
}

func TestInvitationEdgeDelegateResolvesImmediatelyWhenOthersReady(t *testing.T) {
	x, path, _ := privateTable(t, 60)
	v := x.snap(t, x.a, path+"/start", "{}")
	step, deadline := v.Step, v.Deadline
	x.snap(t, x.b, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, step))
	v = x.snap(t, x.c, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, step))
	if v.Step != step {
		t.Fatal("phase resolved before the last human acted or delegated")
	}
	v = command(t, x, x.a, path, step, "delegate")
	if v.Step <= step || v.Table.Paused != "" || len(v.Table.Bots) != 1 || v.Table.Bots[0] != "France" ||
		v.Deadline != deadline {
		t.Fatalf("delegate did not resolve immediately with a fresh deadline: step %d %+v", v.Step, v.Table)
	}
	// Delegating twice is a conflict, and the bot persists over restart.
	x.request(t, x.a, path+"/control", fmt.Sprintf(`{"action":"delegate","step":%d}`, v.Step), 409)
	step = v.Step
	restartHosted(t, x)
	if again := x.snap(t, x.b, path, ""); again.Step != step || len(again.Table.Bots) != 1 {
		t.Fatal("delegated bot did not survive restart")
	}
}

func TestInvitationEdgeDelegateClearsVoteAndDrawExcludesBot(t *testing.T) {
	x, path, _ := privateTable(t, 60)
	v := x.snap(t, x.a, path+"/start", "{}")
	step := v.Step
	command(t, x, x.a, path, step, "draw")
	// A competing pause vote conflicts and must not disturb the draw vote.
	x.request(t, x.b, path+"/control", fmt.Sprintf(`{"action":"pause","step":%d}`, step), 409)
	if again := x.snap(t, x.b, path, ""); again.Table.Vote != "draw" || len(again.Table.Agreed) != 1 {
		t.Fatal("failed competing vote mutated the pending draw vote")
	}
	// Delegation clears the pending vote and all recorded agreements.
	v = command(t, x, x.a, path, step, "delegate")
	if v.Table.Vote != "" || len(v.Table.Agreed) != 0 || len(v.Table.Bots) != 1 || v.Table.Paused != "" {
		t.Fatalf("delegate did not clear the vote: %+v", v.Table)
	}
	// The bot no longer counts: the two remaining humans can pass a draw.
	x.request(t, x.a, path+"/control", fmt.Sprintf(`{"action":"draw","step":%d}`, step), 409)
	command(t, x, x.b, path, step, "draw")
	v = command(t, x, x.c, path, step, "draw")
	if !v.State.Draw || v.Status != "finished" || v.Deadline != 0 || v.Table.Vote != "" {
		t.Fatalf("draw with a delegated bot failed: %+v status %q", v.Table, v.Status)
	}
	restartHosted(t, x)
	if again := x.snap(t, x.b, path, ""); again.Status != "finished" || again.Deadline != 0 {
		t.Fatal("finished draw did not survive restart")
	}
}

func TestInvitationEdgeHostRequiresTwoTransfersInWaitingAndNoJoinsAfterStart(t *testing.T) {
	x := newHostedTable(t)
	body := hostedCreateInput(newRequestID(), "classical", "France", 60)
	v := x.snap(t, x.a, "/games", body[:len(body)-1]+`,"inviteOnly":true}`)
	path := "/games/" + v.ID
	// Even the host cannot start a private table with a single seat.
	x.request(t, x.a, path+"/start", "{}", 409)
	j := x.snap(t, x.b, "/join", tableJoinInput(v.Code, "Germany"))
	if j.Status != "waiting" || j.Step != 0 || j.Deadline != 0 {
		t.Fatal("second seat did not join the waiting room")
	}
	x.request(t, x.b, path+"/start", "{}", 404)
	// Only the current host may transfer hosting, and only while waiting.
	x.request(t, x.b, path+"/control", `{"step":0,"action":"host","nation":"France"}`, 409)
	v = x.snap(t, x.a, path+"/control", `{"step":0,"action":"host","nation":"Germany"}`)
	if v.Table.Host != "Germany" || len(v.People) != 2 || v.People[0] != "France" || v.People[1] != "Germany" {
		t.Fatalf("host transfer moved a seat or picked the wrong host: %+v %v", v.Table, v.People)
	}
	restartHosted(t, x)
	if again := x.snap(t, x.a, path, ""); again.Table.Host != "Germany" {
		t.Fatal("host transfer did not survive restart")
	}
	x.request(t, x.a, path+"/start", "{}", 404)
	v = x.snap(t, x.b, path+"/start", "{}")
	if v.Table.Host != "Germany" || len(v.People) != 2 || len(v.Available) != 0 || v.InviteCode != "" ||
		v.Deadline != x.now.Add(60*time.Minute).UnixMilli() {
		t.Fatalf("two-seat private start by the new host failed: %+v people %v", v.Table, v.People)
	}
	// Once started the roster is locked and hosting is frozen.
	x.request(t, x.c, "/join", tableJoinInput(j.Code, "Austria"), 404)
	x.request(t, x.b, path+"/control", fmt.Sprintf(`{"action":"host","nation":"France","step":%d}`, v.Step), 409)
	restartHosted(t, x)
}

func TestInvitationEdgeEmptyPauseFreezesStepUntilResume(t *testing.T) {
	x, path, _ := privateTable(t, 60)
	v := x.snap(t, x.a, path+"/start", "{}")
	for n := 1; n <= 2; n++ {
		step := v.Step
		x.now = time.UnixMilli(v.Deadline)
		v = x.snap(t, x.a, path, "")
		if n == 1 {
			if v.Step <= step || v.Table.Paused != "" || v.Table.Missed != 1 {
				t.Fatal("first all-human miss should advance, not pause")
			}
			continue
		}
		// The miss that substitutes the last human pauses before advancing.
		if v.Step != step || v.Table.Paused != "empty" || v.Deadline != 0 || len(v.Table.Bots) != 3 {
			t.Fatalf("last-human substitution advanced instead of pausing: step %d want %d %+v", v.Step, step, v.Table)
		}
	}
	pausedStep := v.Step
	x.now = x.now.Add(96 * time.Hour)
	restartHosted(t, x)
	if again := x.snap(t, x.a, path, ""); again.Step != pausedStep || again.Table.Paused != "empty" || again.Deadline != 0 {
		t.Fatal("paused room advanced on restart after its old deadline")
	}
	// Resuming clears only the resumer; the other bots stay bots.
	v = command(t, x, x.c, path, pausedStep, "resume")
	if v.Step != pausedStep || v.Table.Paused != "" || v.Table.Missed != 0 ||
		v.Deadline != x.now.Add(60*time.Minute).UnixMilli() ||
		len(v.Table.Active) != 1 || v.Table.Active[0] != "Austria" || len(v.Table.Bots) != 2 {
		t.Fatalf("empty-pause resume cleared too much: %+v deadline %d", v.Table, v.Deadline)
	}
	deadline := v.Deadline
	restartHosted(t, x)
	if again := x.snap(t, x.c, path, ""); again.Deadline != deadline || again.Step != pausedStep || len(again.Table.Bots) != 2 {
		t.Fatal("resumed room did not survive restart")
	}
	// Bots persist across the next resolved phase.
	v = x.snap(t, x.c, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, pausedStep))
	if v.Step <= pausedStep || len(v.Table.Bots) != 2 || len(v.Table.Active) != 1 {
		t.Fatalf("bots did not persist across the phase after resume: step %d %+v", v.Step, v.Table)
	}
	x.request(t, x.a, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step), 409)
}

func TestInvitationEdgeExpiryBeforeControlAndPendingVoteExpires(t *testing.T) {
	t.Run("pending vote does not stop the deadline", func(t *testing.T) {
		x, path, _ := privateTable(t, 60)
		v := x.snap(t, x.a, path+"/start", "{}")
		step, deadline := v.Step, v.Deadline
		v = command(t, x, x.a, path, step, "pause")
		if v.Table.Vote != "pause" || v.Deadline != deadline {
			t.Fatalf("pending vote was recorded incorrectly: %+v", v.Table)
		}
		x.now = time.UnixMilli(deadline)
		v = x.snap(t, x.a, path, "")
		if v.Step <= step || v.Table.Paused != "" || v.Table.Vote != "" || len(v.Table.Agreed) != 0 ||
			v.Table.Missed != 1 || len(v.Table.Bots) != 0 ||
			v.Deadline != x.now.Add(60*time.Minute).UnixMilli() {
			t.Fatalf("expired pending vote did not count as a miss and clear: step %d %+v", v.Step, v.Table)
		}
	})
	t.Run("control expires the room before checking its step", func(t *testing.T) {
		x, path, _ := privateTable(t, 60)
		v := x.snap(t, x.a, path+"/start", "{}")
		step := v.Step
		x.now = time.UnixMilli(v.Deadline)
		x.request(t, x.a, path+"/control", fmt.Sprintf(`{"action":"pause","step":%d}`, step), 409)
		v = x.snap(t, x.a, path, "")
		if v.Step <= step || v.Table.Missed != 1 || v.Table.Vote != "" || v.Table.Paused != "" || len(v.Table.Bots) != 0 {
			t.Fatalf("control at the deadline did not expire first: step %d %+v", v.Step, v.Table)
		}
		restartHosted(t, x)
		if again := x.snap(t, x.a, path, ""); again.Step != v.Step || again.Table.Missed != 1 || again.Table.Vote != "" {
			t.Fatal("expiry triggered by control did not persist")
		}
	})
}

func TestInvitationEdgeResumeIdempotentWhenAlreadyResumed(t *testing.T) {
	x, path, _ := privateTable(t, 60)
	v := x.snap(t, x.a, path+"/start", "{}")
	step := v.Step
	command(t, x, x.a, path, step, "pause")
	command(t, x, x.b, path, step, "pause")
	v = command(t, x, x.c, path, step, "pause")
	if v.Table.Paused != "vote" || v.Deadline != 0 {
		t.Fatalf("expected vote pause, got %+v deadline %d", v.Table, v.Deadline)
	}

	v = command(t, x, x.b, path, step, "resume")
	if v.Table.Paused != "" || v.Deadline != x.now.Add(60*time.Minute).UnixMilli() {
		t.Fatalf("first resume failed: %+v deadline %d", v.Table, v.Deadline)
	}
	deadline := v.Deadline

	// Late duplicate resume from another active player returns 200 without shifting deadline.
	x.now = x.now.Add(5 * time.Second)
	again := command(t, x, x.c, path, step, "resume")
	if again.Table.Paused != "" || again.Step != step || again.Deadline != deadline {
		t.Fatalf("duplicate resume changed state: step=%d paused=%q deadline=%d want=%d",
			again.Step, again.Table.Paused, again.Deadline, deadline)
	}

	// Watch while not paused returns 409 conflict, not 400.
	x.request(t, x.c, path+"/control", fmt.Sprintf(`{"action":"watch","step":%d}`, step), 409)

	// Delegated bot seat still receives 409 on resume after pause is cleared.
	command(t, x, x.a, path, step, "delegate")
	x.request(t, x.a, path+"/control", fmt.Sprintf(`{"action":"resume","step":%d}`, step), 409)

	// Stale step still receives 409.
	x.request(t, x.b, path+"/control", fmt.Sprintf(`{"action":"resume","step":%d}`, step-1), 409)

	// New pause vote in progress is preserved when stale resume arrives.
	command(t, x, x.b, path, step, "pause")
	stillVoting := command(t, x, x.c, path, step, "resume")
	if stillVoting.Table.Vote != "pause" || len(stillVoting.Table.Agreed) != 1 || stillVoting.Deadline != deadline {
		t.Fatalf("stale resume clobbered in-progress vote: %+v deadline=%d want=%d",
			stillVoting.Table, stillVoting.Deadline, deadline)
	}
}
