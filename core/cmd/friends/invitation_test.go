package main

import (
	"fmt"
	"testing"
	"time"
)

func privateTable(t *testing.T, minutes int) (*table, string, string) {
	t.Helper()
	x := newHostedTable(t)
	body := hostedCreateInput(newRequestID(), "classical", "France", minutes)
	v := x.snap(t, x.a, "/games", body[:len(body)-1]+`,"inviteOnly":true}`)
	path := "/games/" + v.ID
	x.request(t, x.a, path+"/start", "{}", 409)
	for _, pair := range [][2]string{{x.b, "Germany"}, {x.c, "Austria"}} {
		j := x.snap(t, pair[0], "/join", tableJoinInput(v.Code, pair[1]))
		if j.Status != "waiting" || j.Step != 0 || j.Deadline != 0 {
			t.Fatal("joining started play")
		}
	}
	restartHosted(t, x)
	x.request(t, x.b, path+"/start", "{}", 404)
	return x, path, v.Code
}

// A client that cannot prove the invitation would take a seat and lock that player's chats.
func TestInvitationRefusesEarlierClients(t *testing.T) {
	x := newHostedTable(t)
	body := hostedCreateInput(newRequestID(), "classical", "France", 5)
	v := x.snap(t, x.a, "/games", body[:len(body)-1]+`,"inviteOnly":true}`)
	x.request(t, x.b, "/join", hostedJoinInput(v.Code, "Germany"), 404)
	if joined := x.snap(t, x.b, "/join", tableJoinInput(v.Code, "Germany")); len(joined.People) != 2 {
		t.Fatal("current client could not join")
	}
}

func tableJoinInput(code, nation string) string {
	return fmt.Sprintf(`{"code":%q,"nation":%q,"inviteOnly":true}`, code, nation)
}

func TestInvitationStart(t *testing.T) {
	x, path, code := privateTable(t, 720)
	x.request(t, key(), "/join", tableJoinInput(code, "France"), 409)
	v := x.snap(t, x.a, path+"/start", "{}")
	if v.InviteCode != "" || v.Deadline != x.now.Add(12*time.Hour).UnixMilli() || len(v.People) != 3 || len(v.Available) != 0 {
		t.Fatal("incorrect locked roster")
	}
	x.request(t, key(), "/join", tableJoinInput(code, "Italy"), 404)
	x.request(t, key(), "/preview", fmt.Sprintf(`{"code":%q}`, code), 404)
	restartHosted(t, x)
	x.snap(t, x.a, path+"/orders", french)
	x.snap(t, x.b, path+"/orders", german)
	v = x.snap(t, x.c, path+"/orders", `{"step":1,"orders":[]}`)
	if v.Step != 2 || v.Last == nil || len(v.Last.Phases[0].BotThinkMs) != 4 {
		t.Fatal("expected exactly four bots")
	}
}

func TestInvitationPauseAndReturn(t *testing.T) {
	for _, m := range []int{1, 5, 60, 720, 1440} {
		t.Run(fmt.Sprint(m), func(t *testing.T) {
			x, path, _ := privateTable(t, m)
			v := x.snap(t, x.a, path+"/start", "{}")
			limit := 2
			if m <= 5 {
				limit = 3
			}
			moves := 0
			for n := 0; n < 12 && v.Table.Paused == ""; n++ {
				if v.State.Phase.Type == "Movement" {
					moves++
				}
				x.now = time.UnixMilli(v.Deadline)
				v = x.snap(t, x.a, path, "")
				if v.Table.Missed != moves {
					t.Fatal("non-movement counted")
				}
			}
			if moves != limit || v.Table.Paused != "empty" || v.Deadline != 0 || len(v.Table.Bots) != 3 {
				t.Fatal("game did not pause")
			}
			x.now = x.now.Add(48 * time.Hour)
			restartHosted(t, x)
			if again := x.snap(t, x.b, path, ""); again.Step != v.Step || again.Table.Paused != "empty" {
				t.Fatal("advanced on pause")
			}
			v = command(t, x, x.b, path, v.Step, "resume")
			if v.Deadline != x.now.Add(time.Duration(m)*time.Minute).UnixMilli() || v.Table.Missed != 0 || len(v.Table.Active) != 1 {
				t.Fatal("bad resume")
			}
			v = command(t, x, x.a, path, v.Step, "return")
			if len(v.Table.Returning) != 1 || !v.Ready {
				t.Fatal("immediate reclaim")
			}
			x.request(t, x.a, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step), 409)
			v = x.snap(t, x.b, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step))
			if len(v.Table.Active) != 2 || len(v.Table.Returning) != 0 || v.Table.Missed != 0 {
				t.Fatal("reclaim lost")
			}
			restartHosted(t, x)
		})
	}
}
func command(t *testing.T, x *table, token, path string, step int, action string) snapshot {
	t.Helper()
	return x.snap(t, token, path+"/control", fmt.Sprintf(`{"action":%q,"step":%d}`, action, step))
}
func TestInvitationHostVoteAndDraw(t *testing.T) {
	x, path, _ := privateTable(t, 5)
	v := x.snap(t, x.a, path+"/control", `{"step":0,"action":"host","nation":"Austria"}`)
	if v.Table.Host != "Austria" || v.People[0] != "France" {
		t.Fatal("host moved seats")
	}
	x.request(t, x.a, path+"/start", "{}", 404)
	x.request(t, x.a, path+"/cancel", "{}", 404)
	x.snap(t, x.c, path+"/start", "{}")
	x.request(t, key(), path+"/control", `{"action":"draw","step":1}`, 404)
	command(t, x, x.a, path, 1, "pause")
	command(t, x, x.b, path, 1, "pause")
	v = command(t, x, x.c, path, 1, "pause")
	if v.Table.Paused != "vote" || v.Deadline != 0 {
		t.Fatal("vote failed")
	}
	restartHosted(t, x)
	command(t, x, x.b, path, 1, "resume")
	command(t, x, x.a, path, 1, "delegate")
	command(t, x, x.c, path, 1, "draw")
	v = command(t, x, x.b, path, 1, "draw")
	if !v.State.Draw || v.Status != "finished" || v.Deadline != 0 {
		t.Fatal("draw failed")
	}
	restartHosted(t, x)
}
func TestInvitationConfirmedHoldResetsMiss(t *testing.T) {
	x, path, _ := privateTable(t, 60)
	v := x.snap(t, x.a, path+"/start", "{}")
	x.now = time.UnixMilli(v.Deadline)
	v = x.snap(t, x.a, path, "")
	if v.Table.Missed != 1 {
		t.Fatal("missing first warning")
	}
	v = x.snap(t, x.a, path+"/orders", fmt.Sprintf(`{"step":%d,"orders":[]}`, v.Step))
	if v.Table.Missed != 0 {
		t.Fatal("confirmed hold still counted as missed")
	}
	x.now = time.UnixMilli(v.Deadline)
	v = x.snap(t, x.a, path, "")
	if v.Table.Paused != "" || len(v.Table.Bots) != 2 || len(v.Table.Active) != 1 {
		t.Fatal("one human remains")
	}
}
