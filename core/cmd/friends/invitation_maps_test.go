package main

import (
	"testing"

	"greatpowers/core/variants"
)

func TestInvitationEveryOnlineMap(t *testing.T) {
	maps := 0
	for _, variant := range variants.All() {
		entry, allowed := variants.GetFriends(variant.ID)
		if !allowed {
			continue
		}
		maps++
		t.Run(entry.ID, func(t *testing.T) {
			x := newHostedTable(t)
			nations := entry.SortedNations()
			body := hostedCreateInput(newRequestID(), entry.ID, string(nations[0]), 720)
			host := x.snap(t, x.a, "/games", body[:len(body)-1]+`,"inviteOnly":true}`)
			preview := hostedPreview(t, x, x.b, host.Code)
			if !preview.InviteOnly || preview.RoomID != host.ID || len(preview.Available) != len(nations)-1 {
				t.Fatal("wrong invitation preview")
			}
			path := "/games/" + host.ID
			joined := x.snap(t, x.b, "/join", tableJoinInput(host.Code, string(nations[1])))
			if joined.Status != "waiting" || joined.Deadline != 0 {
				t.Fatal("premature start")
			}
			restartHosted(t, x)
			v := x.snap(t, x.a, path+"/start", "{}")
			if v.Table == nil || len(v.Table.Computer) != len(nations)-2 || len(v.Table.Active) != 2 || v.InviteCode != "" {
				t.Fatal("starting roster")
			}
			command(t, x, x.a, path, v.Step, "pause")
			v = command(t, x, x.b, path, v.Step, "pause")
			if v.Deadline != 0 || v.Table.Paused != "vote" {
				t.Fatal("vote did not pause")
			}
			restartHosted(t, x)
			v = command(t, x, x.b, path, v.Step, "resume")
			command(t, x, x.a, path, v.Step, "draw")
			command(t, x, x.b, path, v.Step, "draw")
			restartHosted(t, x)
			for _, who := range []string{x.a, x.b} {
				final := x.snap(t, who, path, "")
				if final.Status != "finished" || !final.State.Draw || final.Deadline != 0 {
					t.Fatal("draw lost on restart")
				}
			}
		})
	}
	if maps != 12 {
		t.Fatalf("unexpected online map count %d", maps)
	}
}
