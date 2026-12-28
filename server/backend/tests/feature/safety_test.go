package feature_test

import (
	"encoding/json"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"testing"
)

func TestSOSAckNotifiesCircle(t *testing.T) {
	e := newTestEnv(t)

	code, out := e.do(e.owner, "POST", "/v1/sos", map[string]any{"reason": "sos"})
	if code != 200 {
		t.Fatalf("trigger sos: code=%d out=%v", code, out)
	}
	var alertID, content string
	if err := e.svc.DB.QueryRow(
		`SELECT content FROM push_notifications WHERE type='sos' AND readUserId='member1' ORDER BY rowid DESC LIMIT 1`,
	).Scan(&content); err != nil {
		t.Fatalf("sos push doc for member not found: %v", err)
	}
	var sosPayload map[string]any
	if err := json.Unmarshal([]byte(content), &sosPayload); err != nil {
		t.Fatal(err)
	}
	alertID, _ = sosPayload["alertId"].(string)
	if alertID == "" {
		t.Fatalf("sos push content missing alertId: %v", sosPayload)
	}

	// member acknowledges the SOS
	code, out = e.do(e.member, "POST", "/v1/sos/ack", map[string]any{"alertId": alertID})
	if code != 200 || out["acknowledged"] != true {
		t.Fatalf("ack: code=%d out=%v", code, out)
	}
	var ackContent string
	if err := e.svc.DB.QueryRow(
		`SELECT content FROM push_notifications WHERE type='sos_ack' AND readUserId='owner1' ORDER BY rowid DESC LIMIT 1`,
	).Scan(&ackContent); err != nil {
		t.Fatalf("sos_ack push doc for owner not found: %v", err)
	}
	var ackPayload map[string]any
	if err := json.Unmarshal([]byte(ackContent), &ackPayload); err != nil {
		t.Fatal(err)
	}
	if ackPayload["ackUserId"] != "member1" || ackPayload["memberUserId"] != "owner1" || ackPayload["alertId"] != alertID {
		t.Fatalf("unexpected ack payload: %v", ackPayload)
	}
	var ackUser string
	if err := e.svc.DB.QueryRow(`SELECT ackUserId FROM sos_alerts WHERE "$id" = ?`, alertID).Scan(&ackUser); err != nil || ackUser != "member1" {
		t.Fatalf("sos_alerts ackUser=%q err=%v", ackUser, err)
	}

	// repeat ack is idempotent and does not create another notification
	code, out = e.do(e.member, "POST", "/v1/sos/ack", map[string]any{"alertId": alertID})
	if code != 200 || out["notified"].(float64) != 0 {
		t.Fatalf("repeat ack: code=%d out=%v", code, out)
	}
	var ackCount int
	if err := e.svc.DB.QueryRow(`SELECT count(*) FROM push_notifications WHERE type='sos_ack' AND readUserId='owner1'`).Scan(&ackCount); err != nil || ackCount != 1 {
		t.Fatalf("owner ack notifications=%d err=%v want 1", ackCount, err)
	}

	// outsider cannot acknowledge a group SOS
	code, _ = e.do(e.other, "POST", "/v1/sos/ack", map[string]any{"alertId": alertID})
	if code != 403 {
		t.Fatalf("outsider ack code=%d want 403", code)
	}
}

func TestSpeedLimitPackServesConfiguredFile(t *testing.T) {
	e := newTestEnv(t)
	path := filepath.Join(t.TempDir(), "speed-limits.txt")
	if err := os.WriteFile(path, []byte("#whereabouts-speedlimits v1 cell=0.0005\n1,2,50\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	e.svc.Server.SpeedLimitPackPath = path

	resp, err := http.Get(e.base + "/v1/speed-limits/pack")
	if err != nil {
		t.Fatal(err)
	}
	body, _ := io.ReadAll(resp.Body)
	resp.Body.Close()
	if resp.StatusCode != 200 || string(body) != "#whereabouts-speedlimits v1 cell=0.0005\n1,2,50\n" {
		t.Fatalf("pack response: code=%d body=%q", resp.StatusCode, string(body))
	}

	e.svc.Server.SpeedLimitPackPath = filepath.Join(t.TempDir(), "missing.txt")
	resp, err = http.Get(e.base + "/v1/speed-limits/pack")
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != 404 {
		t.Fatalf("missing pack code=%d want 404", resp.StatusCode)
	}
}
