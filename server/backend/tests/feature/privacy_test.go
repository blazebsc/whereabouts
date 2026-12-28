package feature_test

import (
	"io"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestPlaceSearchPrivacyMode(t *testing.T) {
	e := newTestEnv(t)
	hits := 0
	photon := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hits++
		w.Header().Set("Content-Type", "application/json")
		_, _ = io.WriteString(w, `{"features":[{"properties":{"name":"Cafe","street":"Main","housenumber":"1","city":"Town","country":"X"},"geometry":{"coordinates":[4.9,52.3]}}]}`)
	}))
	defer photon.Close()

	// Default: geocoding is disabled and makes no outbound request.
	code, out := e.do(e.owner, "POST", "/v1/places/search", map[string]any{"address": "Cafe"})
	if code != 200 || out["disabled"] != true {
		t.Fatalf("disabled search: code=%d out=%v", code, out)
	}
	if results, ok := out["results"].([]any); !ok || len(results) != 0 {
		t.Fatalf("disabled search results: %v", out["results"])
	}
	if hits != 0 {
		t.Fatalf("disabled search contacted geocoder: hits=%d", hits)
	}

	// Configured self-hosted Photon: request is proxied and result normalized.
	cfg := e.svc.Admin.Config.Get()
	cfg.PhotonURL = photon.URL
	if err := e.svc.Admin.Config.Save(e.svc.DB, cfg); err != nil {
		t.Fatalf("save photon URL: %v", err)
	}
	code, out = e.do(e.owner, "POST", "/v1/places/search", map[string]any{"address": "Cafe", "language": "en-US"})
	if code != 200 || out["disabled"] == true {
		t.Fatalf("enabled search: code=%d out=%v", code, out)
	}
	if hits != 1 {
		t.Fatalf("enabled search hits=%d want 1", hits)
	}
	results, _ := out["results"].([]any)
	if len(results) != 1 {
		t.Fatalf("enabled search results=%v", out["results"])
	}
	first, _ := results[0].(map[string]any)
	if first["title"] != "Cafe" || first["lat"] != 52.3 || first["lng"] != 4.9 {
		t.Fatalf("normalized result=%v", first)
	}

	// Clearing the URL disables search again without restart and stops calls.
	cfg.PhotonURL = ""
	if err := e.svc.Admin.Config.Save(e.svc.DB, cfg); err != nil {
		t.Fatalf("clear photon URL: %v", err)
	}
	code, out = e.do(e.owner, "POST", "/v1/places/search", map[string]any{"address": "Cafe"})
	if code != 200 || out["disabled"] != true || hits != 1 {
		t.Fatalf("re-disabled search: code=%d out=%v hits=%d", code, out, hits)
	}
}
