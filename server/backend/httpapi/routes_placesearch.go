package httpapi

// POST /places/search — geocoder proxy (placesSearch.js): forwards the
// address to Photon and normalizes the results for the app's picker.

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"
)

func (s *Server) handlePlacesSearch(w http.ResponseWriter, r *http.Request) {
	if _, ok := s.requireUser(w, r); !ok {
		return
	}
	var body struct {
		Address  string  `json:"address"`
		Language string  `json:"language"`
		Lat      float64 `json:"lat"`
		Lng      float64 `json:"lng"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || strings.TrimSpace(body.Address) == "" {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing address")
		return
	}
	lang := strings.Split(body.Language, "-")[0]
	if lang == "" {
		lang = "en"
	}
	params := url.Values{"q": {body.Address}, "limit": {"8"}, "lang": {lang}}
	if body.Lat != 0 || body.Lng != 0 {
		params.Set("lat", fmt.Sprint(body.Lat))
		params.Set("lon", fmt.Sprint(body.Lng))
	}

	photon := ""
	if s.Admin != nil && s.Admin.Config != nil {
		photon = strings.TrimRight(strings.TrimSpace(s.Admin.Config.Get().PhotonURL), "/")
	}
	// Privacy mode: no geocoder configured (or an invalid one) means no
	// outbound request at all. Clients surface the disabled flag clearly.
	if u, err := url.Parse(photon); photon == "" || err != nil ||
		(u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		OK(w, map[string]any{"results": []any{}, "disabled": true})
		return
	}
	client := &http.Client{Timeout: 8 * time.Second}
	resp, err := client.Get(photon + "/api?" + params.Encode())
	if err != nil || resp.StatusCode != 200 {
		// fall back to English, then to an empty result set (the JS contract)
		if lang != "en" {
			params.Set("lang", "en")
			resp, err = client.Get(photon + "/api?" + params.Encode())
		}
		if err != nil || resp.StatusCode != 200 {
			OK(w, map[string]any{"results": []any{}})
			return
		}
	}
	defer resp.Body.Close()
	geo, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		OK(w, map[string]any{"results": []any{}})
		return
	}
	var g struct {
		Features []struct {
			Properties struct {
				Name        string `json:"name"`
				Street      string `json:"street"`
				Housenumber string `json:"housenumber"`
				City        string `json:"city"`
				State       string `json:"state"`
				Country     string `json:"country"`
			} `json:"properties"`
			Geometry struct {
				Coordinates []float64 `json:"coordinates"`
			} `json:"geometry"`
		} `json:"features"`
	}
	if json.Unmarshal(geo, &g) != nil {
		OK(w, map[string]any{"results": []any{}})
		return
	}
	results := []map[string]any{}
	for _, f := range g.Features {
		p := f.Properties
		street := strings.Trim(strings.Join([]string{p.Street, p.Housenumber}, " "), " ")
		var parts []string
		for _, s := range []string{street, p.City, p.State, p.Country} {
			if s != "" {
				parts = append(parts, s)
			}
		}
		lat, lng := 0.0, 0.0
		if len(f.Geometry.Coordinates) >= 2 {
			lng = f.Geometry.Coordinates[0]
			lat = f.Geometry.Coordinates[1]
		}
		title := p.Name
		if title == "" {
			title = street
		}
		if title == "" {
			title = p.City
		}
		if title == "" {
			title = body.Address
		}
		results = append(results, map[string]any{
			"title":   title,
			"address": strings.Join(parts, ", "),
			"lat":     lat,
			"lng":     lng,
		})
	}
	OK(w, map[string]any{"results": results})
}
