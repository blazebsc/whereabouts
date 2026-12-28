package admin

// ServerConfig — the operator-editable settings, persisted in the server_config
// table as one JSON blob and merged over defaults at boot. Handlers read the
// live value through ConfigStore.Get() so panel edits apply without restarts
// (except where noted).

import (
	"database/sql"
	"encoding/json"
	"net/url"
	"sync"
)

// PlanConfig — one plan's limits/features (the free plan today; the shape
// matches the app's plan parser exactly).
type PlanConfig struct {
	PlanType                   string `json:"planType"`
	GroupsLimit                int64  `json:"groupsLimit"`
	MembersLimit               int64  `json:"membersLimit"`
	DevicesLimit               int64  `json:"devicesLimit"`
	PlacesLimit                int64  `json:"placesLimit"`
	PrivacyZonesLimit          int64  `json:"privacyZonesLimit"`
	PersonalPlacesLimit        int64  `json:"personalPlacesLimit"`
	HistoryDaysLimit           int64  `json:"historyDaysLimit"`
	PersonalHistoryDaysLimit   int64  `json:"personalHistoryDaysLimit"`
	ParalinoIdsLimit           int64  `json:"paralinoIdsLimit"`
	PersonalDevicesLimit       int64  `json:"personalDevicesLimit"`
	HasLocationRequests        bool   `json:"hasLocationRequests"`
	HasOngoingRealtime         bool   `json:"hasOngoingRealtime"`
	HasBestLocationPerformance bool   `json:"hasBestLocationPerformance"`
	HasSharingAlerts           bool   `json:"hasSharingAlerts"`
	HasLowBatteryAlerts        bool   `json:"hasLowBatteryAlerts"`
	HasPersonalSpace           bool   `json:"hasPersonalSpace"`
}

// Settings — everything the panel edits.
type Settings struct {
	EmailEnabled                bool         `json:"emailEnabled"`
	RegistrationOpen            bool         `json:"registrationOpen"`
	MaintenanceMode             bool         `json:"maintenanceMode"`
	SessionTTLDays              int          `json:"sessionTTLDays"`
	AdminSessionHours           int          `json:"adminSessionHours"`
	PhotonURL                   string       `json:"photonURL"`
	MapTilerToken               string       `json:"mapTilerToken"`
	MaxShareHours               int          `json:"maxShareHours"`
	BulkLocationAPIThreshold    int          `json:"bulkLocationApiThreshold"`
	PlanGracePeriodFallbackSecs int          `json:"planGracePeriodFallbackSeconds"`
	DefaultPremiumPlan          string       `json:"defaultPremiumPlan"`
	RequestLogLines             int          `json:"requestLogLines"`
	Plans                       []PlanConfig `json:"plans"`
}

// defaults — the values the server shipped with.
func defaults() Settings {
	return Settings{
		EmailEnabled:      true,
		RegistrationOpen:  true,
		MaintenanceMode:   false,
		SessionTTLDays:    90,
		AdminSessionHours: 12,
		// Empty disables remote place search entirely (privacy-preserving
		// default: no third-party geocoder is contacted until an operator
		// configures one). Point this at a self-hosted Photon instance.
		PhotonURL:                   "",
		MapTilerToken:               "",
		MaxShareHours:               72,
		BulkLocationAPIThreshold:    3,
		PlanGracePeriodFallbackSecs: 43200,
		DefaultPremiumPlan:          "free",
		RequestLogLines:             200,
		Plans: []PlanConfig{{
			PlanType:                   "free",
			GroupsLimit:                999999,
			MembersLimit:               999999,
			DevicesLimit:               999999,
			PlacesLimit:                999999,
			PrivacyZonesLimit:          999999,
			PersonalPlacesLimit:        999999,
			HistoryDaysLimit:           -1,
			PersonalHistoryDaysLimit:   -1,
			ParalinoIdsLimit:           999999,
			PersonalDevicesLimit:       999999,
			HasLocationRequests:        true,
			HasOngoingRealtime:         true,
			HasBestLocationPerformance: true,
			HasSharingAlerts:           true,
			HasLowBatteryAlerts:        true,
			HasPersonalSpace:           true,
		}},
	}
}

// ConfigStore holds the live settings, loaded from the DB at boot and updated
// by the panel.
type ConfigStore struct {
	mu  sync.RWMutex
	val Settings
}

// LoadConfig reads the persisted settings (or falls back to defaults).
func LoadConfig(db *sql.DB) *ConfigStore {
	c := &ConfigStore{val: defaults()}
	var blob string
	err := db.QueryRow(`SELECT value FROM server_config WHERE key = 'main'`).Scan(&blob)
	if err == nil && blob != "" {
		var s Settings
		if json.Unmarshal([]byte(blob), &s) == nil {
			// merge over defaults so new fields survive old rows
			c.val.EmailEnabled = s.EmailEnabled
			c.val.RegistrationOpen = s.RegistrationOpen
			c.val.MaintenanceMode = s.MaintenanceMode
			if s.SessionTTLDays > 0 {
				c.val.SessionTTLDays = s.SessionTTLDays
			}
			if s.AdminSessionHours > 0 {
				c.val.AdminSessionHours = s.AdminSessionHours
			}
			if s.PhotonURL != "" {
				c.val.PhotonURL = s.PhotonURL
			}
			c.val.MapTilerToken = s.MapTilerToken
			if s.MaxShareHours > 0 {
				c.val.MaxShareHours = s.MaxShareHours
			}
			if s.BulkLocationAPIThreshold > 0 {
				c.val.BulkLocationAPIThreshold = s.BulkLocationAPIThreshold
			}
			if s.PlanGracePeriodFallbackSecs > 0 {
				c.val.PlanGracePeriodFallbackSecs = s.PlanGracePeriodFallbackSecs
			}
			if s.DefaultPremiumPlan != "" {
				c.val.DefaultPremiumPlan = s.DefaultPremiumPlan
			}
			if s.RequestLogLines > 0 {
				c.val.RequestLogLines = s.RequestLogLines
			}
			if len(s.Plans) > 0 {
				c.val.Plans = s.Plans
			}
		}
	}
	return c
}

// DefaultPlanConfig returns the built-in plan shipped with the server.
func DefaultPlanConfig() PlanConfig {
	return defaults().Plans[0]
}

// ActivePlan returns the plan new resources are checked against: the plan
// matching DefaultPremiumPlan, else the first configured plan, else the
// built-in default. Safe on a nil store.
func (c *ConfigStore) ActivePlan() PlanConfig {
	if c == nil {
		return DefaultPlanConfig()
	}
	s := c.Get()
	if len(s.Plans) == 0 {
		return DefaultPlanConfig()
	}
	for _, p := range s.Plans {
		if p.PlanType == s.DefaultPremiumPlan {
			return p
		}
	}
	return s.Plans[0]
}

// Get returns the live settings.
func (c *ConfigStore) Get() Settings {
	c.mu.RLock()
	defer c.mu.RUnlock()
	return c.val
}

// SetPhotonURL overrides the geocoder URL at boot (used by PHOTON_URL).
func (c *ConfigStore) SetPhotonURL(u string) {
	c.mu.Lock()
	c.val.PhotonURL = u
	c.mu.Unlock()
}

// Save validates and persists new settings.
func (c *ConfigStore) Save(db *sql.DB, s Settings) error {
	if s.SessionTTLDays < 1 || s.SessionTTLDays > 3650 {
		return errBadConfig("sessionTTLDays must be 1..3650")
	}
	if s.AdminSessionHours < 1 || s.AdminSessionHours > 168 {
		return errBadConfig("adminSessionHours must be 1..168")
	}
	if s.MaxShareHours < 1 || s.MaxShareHours > 8760 {
		return errBadConfig("maxShareHours must be 1..8760")
	}
	if s.BulkLocationAPIThreshold < 1 || s.BulkLocationAPIThreshold > 1000 {
		return errBadConfig("bulkLocationApiThreshold must be 1..1000")
	}
	if s.PlanGracePeriodFallbackSecs < 60 || s.PlanGracePeriodFallbackSecs > 2592000 {
		return errBadConfig("planGracePeriodFallbackSeconds must be 60..2592000")
	}
	if s.RequestLogLines < 10 || s.RequestLogLines > 10000 {
		return errBadConfig("requestLogLines must be 10..10000")
	}
	if s.DefaultPremiumPlan == "" {
		return errBadConfig("defaultPremiumPlan is required")
	}
	if s.PhotonURL != "" {
		u, err := url.Parse(s.PhotonURL)
		if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
			return errBadConfig("photonURL must be an http(s) URL, or empty to disable place search")
		}
	}
	if len(s.Plans) == 0 {
		return errBadConfig("at least one plan is required")
	}
	defaultPlanExists := false
	for i := range s.Plans {
		if s.Plans[i].PlanType == "" {
			return errBadConfig("planType is required")
		}
		if s.Plans[i].PlanType == s.DefaultPremiumPlan {
			defaultPlanExists = true
		}
		// -1 means unlimited for the history-day limits; every other
		// limit must be non-negative
		limits := []struct {
			name  string
			value int64
			minOK bool // -1 permitted
		}{
			{"groupsLimit", s.Plans[i].GroupsLimit, false},
			{"membersLimit", s.Plans[i].MembersLimit, false},
			{"devicesLimit", s.Plans[i].DevicesLimit, false},
			{"placesLimit", s.Plans[i].PlacesLimit, false},
			{"privacyZonesLimit", s.Plans[i].PrivacyZonesLimit, false},
			{"personalPlacesLimit", s.Plans[i].PersonalPlacesLimit, false},
			{"historyDaysLimit", s.Plans[i].HistoryDaysLimit, true},
			{"personalHistoryDaysLimit", s.Plans[i].PersonalHistoryDaysLimit, true},
			{"paralinoIdsLimit", s.Plans[i].ParalinoIdsLimit, false},
			{"personalDevicesLimit", s.Plans[i].PersonalDevicesLimit, false},
		}
		for _, lim := range limits {
			if lim.value < 0 && !(lim.minOK && lim.value == -1) {
				return errBadConfig(lim.name + " must be >= 0 (or -1 for unlimited history)")
			}
		}
	}
	if !defaultPlanExists {
		return errBadConfig("defaultPremiumPlan must match one of the plans")
	}
	blob, err := json.Marshal(s)
	if err != nil {
		return err
	}
	if _, err := db.Exec(`INSERT INTO server_config (key, value) VALUES ('main', ?)
		ON CONFLICT(key) DO UPDATE SET value = excluded.value`, string(blob)); err != nil {
		return err
	}
	c.mu.Lock()
	c.val = s
	c.mu.Unlock()
	return nil
}

type badConfigError string

func (e badConfigError) Error() string { return string(e) }

func errBadConfig(msg string) error { return badConfigError(msg) }
