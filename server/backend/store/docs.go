package store

import (
	"crypto/rand"
	"database/sql"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"log/slog"
	"strings"
	"sync"
	"time"
)

// Generic document layer. Documents
// are rows in the typed tables; the layer handles id generation, column
// filtering (unknown keys in `data` are dropped, matching the wire contract's
// attribute validation), and the audit timestamps the app's models read.

// jsonMarker tags values that were JSON-encoded on write so the read path
// can decode them without touching client strings that merely look like JSON.
const jsonMarker = "\x00json:"

type Query struct {
	Method    string // equal, notEqual, lessThan, lessThanEqual, greaterThan, greaterThanEqual, isNull, isNotNull, orderDesc, orderAsc, limit
	Attribute string
	Values    []any
}

// ToDocID sanitizes to [A-Za-z0-9._-], cap 36.
func ToDocID(raw string) string {
	var b strings.Builder
	for _, r := range raw {
		if (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') || r == '.' || r == '_' || r == '-' {
			b.WriteRune(r)
		} else {
			b.WriteRune('_')
		}
	}
	out := b.String()
	if len(out) > 36 {
		out = out[:36]
	}
	if out == "" {
		out = "doc"
	}
	return out
}

// NewID returns 32 hex chars.
func NewID() string {
	b := make([]byte, 16)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

type DocRegistry struct {
	mu      sync.RWMutex
	columns map[string]map[string]string // table -> column -> declared type
}

func NewDocRegistry() *DocRegistry {
	return &DocRegistry{columns: map[string]map[string]string{}}
}

// Register caches a table's columns (from PRAGMA table_info at boot, or on
// first use). Unknown tables get registered as empty and learned lazily.
func (r *DocRegistry) Register(db *sql.DB, table string) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, ok := r.columns[table]; ok {
		return nil
	}
	cols := map[string]string{}
	rows, err := db.Query(`SELECT * FROM "` + table + `" LIMIT 0`)
	if err != nil {
		return err
	}
	defer rows.Close()
	names, err := rows.Columns()
	if err != nil {
		return err
	}
	for _, name := range names {
		cols[name] = "TEXT"
	}
	r.columns[table] = cols
	return nil
}

func (r *DocRegistry) Columns(table string) (map[string]string, bool) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	c, ok := r.columns[table]
	return c, ok
}

// FilterData drops keys that aren't registered columns and returns the
// column names + values in stable order.
func (r *DocRegistry) FilterData(table string, data map[string]any) (cols []string, vals []any, err error) {
	c, ok := r.Columns(table)
	if !ok {
		return nil, nil, fmt.Errorf("unknown table %q", table)
	}
	for k, v := range data {
		if _, isCol := c[k]; !isCol || strings.HasPrefix(k, "$") {
			continue
		}
		// arrays/maps (groupPlans, locationIds...) store as JSON text with a
		// marker prefix — the read path decodes ONLY marked values, so plain
		// strings that happen to look like JSON (loginAlg) stay strings
		switch v.(type) {
		case []any, map[string]any, []string, []int:
			if b, err := json.Marshal(v); err == nil {
				v = jsonMarker + string(b)
			}
		}
		cols = append(cols, k)
		vals = append(vals, v)
	}
	return cols, vals, nil
}

// DocStore — typed handle over the raw DB with the doc semantics.
type DocStore struct {
	DB       *sql.DB
	Registry *DocRegistry
}

func NewDocStore(db *sql.DB) *DocStore {
	return &DocStore{DB: db, Registry: NewDocRegistry()}
}

func (d *DocStore) ensureTable(table string) error {
	return d.Registry.Register(d.DB, table)
}

// Create inserts a document. Fails with a 409-equivalent error if the
// deterministic id already exists (ErrDuplicate).
var ErrDuplicate = fmt.Errorf("document already exists")

func (d *DocStore) Create(table, docID string, data map[string]any) (map[string]any, error) {
	if err := d.ensureTable(table); err != nil {
		return nil, err
	}
	if docID == "" {
		docID = NewID()
	}
	cols, vals, err := d.Registry.FilterData(table, data)
	if err != nil {
		return nil, err
	}
	if rc, _ := d.Registry.Columns(table); len(rc) == 0 {
		slog.Error("registry empty for table", "table", table)
	}
	cols = append(cols, "$id", "$createdAt", "$updatedAt")
	vals = append(vals, docID, timeNowUTC(), timeNowUTC())

	ph := make([]string, len(cols))
	for i := range ph {
		ph[i] = "?"
	}
	q := `INSERT INTO "` + table + `" (` + quoteCols(cols) + `) VALUES (` + strings.Join(ph, ",") + `)`
	if _, err := d.DB.Exec(q, vals...); err != nil {
		if strings.Contains(err.Error(), "UNIQUE constraint") {
			return nil, ErrDuplicate
		}
		return nil, fmt.Errorf("insert into %s (cols=%v): %w", table, cols, err)
	}
	return d.Get(table, docID)
}

var ErrNotFound = fmt.Errorf("document not found")

func (d *DocStore) Get(table, docID string) (map[string]any, error) {
	if err := d.ensureTable(table); err != nil {
		return nil, err
	}
	rows, err := d.DB.Query(`SELECT * FROM "`+table+`" WHERE "$id" = ?`, docID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	docs, err := scanRows(rows, table)
	if err != nil {
		return nil, err
	}
	if len(docs) == 0 {
		return nil, ErrNotFound
	}
	return docs[0], nil
}

// List runs the query list (WHERE + ORDER + LIMIT) against a table.
func (d *DocStore) List(table string, queries []Query) ([]map[string]any, error) {
	if err := d.ensureTable(table); err != nil {
		return nil, err
	}
	_, ok := d.Registry.Columns(table)
	if !ok {
		return nil, fmt.Errorf("unknown table %q", table)
	}
	where, args, order, limit := buildWhere(table, queries, d.Registry)
	q := `SELECT * FROM "` + table + `"` + where + order
	if limit > 0 {
		q += fmt.Sprintf(" LIMIT %d", limit)
	}
	rows, err := d.DB.Query(q, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanRows(rows, table)
}

func (d *DocStore) Update(table, docID string, data map[string]any) (map[string]any, error) {
	if err := d.ensureTable(table); err != nil {
		return nil, err
	}
	cols, vals, err := d.Registry.FilterData(table, data)
	if err != nil {
		return nil, err
	}
	if len(cols) == 0 {
		return d.Get(table, docID)
	}
	sets := make([]string, len(cols))
	for i, c := range cols {
		sets[i] = `"` + c + `" = ?`
	}
	cols = append(cols, "$updatedAt")
	vals = append(vals, timeNowUTC())
	vals = append(vals, docID)
	q := `UPDATE "` + table + `" SET ` + strings.Join(sets, ", ") + `, "$updatedAt" = ? WHERE "$id" = ?`
	if _, err := d.DB.Exec(q, vals...); err != nil {
		return nil, err
	}
	return d.Get(table, docID)
}

func (d *DocStore) Delete(table, docID string) error {
	_, err := d.DB.Exec(`DELETE FROM "`+table+`" WHERE "$id" = ?`, docID)
	return err
}

func quoteCols(cols []string) string {
	q := make([]string, len(cols))
	for i, c := range cols {
		q[i] = `"` + c + `"`
	}
	return strings.Join(q, ",")
}

func buildWhere(table string, queries []Query, reg *DocRegistry) (string, []any, string, int) {
	cols, _ := reg.Columns(table)
	var clauses []string
	var args []any
	order := ""
	limit := 0
	for _, q := range queries {
		// only reference registered columns
		if _, ok := cols[q.Attribute]; !ok && q.Method != "limit" {
			continue
		}
		col := `"` + q.Attribute + `"`
		switch q.Method {
		case "equal":
			ph := make([]string, len(q.Values))
			for i, v := range q.Values {
				ph[i] = "?"
				args = append(args, v)
			}
			clauses = append(clauses, col+" IN ("+strings.Join(ph, ",")+")")
		case "notEqual":
			ph := make([]string, len(q.Values))
			for i, v := range q.Values {
				ph[i] = "?"
				args = append(args, v)
			}
			clauses = append(clauses, col+" NOT IN ("+strings.Join(ph, ",")+")")
		case "lessThan":
			clauses = append(clauses, col+" < ?")
			args = append(args, q.Values[0])
		case "lessThanEqual":
			clauses = append(clauses, col+" <= ?")
			args = append(args, q.Values[0])
		case "greaterThan":
			clauses = append(clauses, col+" > ?")
			args = append(args, q.Values[0])
		case "greaterThanEqual":
			clauses = append(clauses, col+" >= ?")
			args = append(args, q.Values[0])
		case "isNull":
			clauses = append(clauses, col+" IS NULL")
		case "isNotNull":
			clauses = append(clauses, col+" IS NOT NULL")
		case "orderDesc":
			order = " ORDER BY " + col + " DESC"
		case "orderAsc":
			order = " ORDER BY " + col + " ASC"
		case "limit":
			if len(q.Values) > 0 {
				if n, ok := q.Values[0].(int); ok {
					limit = n
				}
			}
		}
	}
	where := ""
	if len(clauses) > 0 {
		where = " WHERE " + strings.Join(clauses, " AND ")
	}
	return where, args, order, limit
}

// booleanColumns are stored as INTEGER 0/1 in SQLite but the wire contract
// (and the app's strict casts) requires real JSON booleans.
var booleanColumns = map[string]map[string]bool{
	"places":              {"private": true, "isInPersonalSpace": true},
	"personal_group_keys": {"isArchived": true},
	"users":               {"emailVerification": true},
}

func scanRows(rows *sql.Rows, table string) ([]map[string]any, error) {
	cols, err := rows.Columns()
	if err != nil {
		return nil, err
	}
	var out []map[string]any
	for rows.Next() {
		vals := make([]any, len(cols))
		ptrs := make([]any, len(cols))
		for i := range vals {
			ptrs[i] = &vals[i]
		}
		if err := rows.Scan(ptrs...); err != nil {
			return nil, err
		}
		doc := map[string]any{}
		for i, c := range cols {
			v := vals[i]
			if b, ok := v.([]byte); ok {
				v = string(b)
			}
			// decode only values the write path marked as JSON
			if s, ok := v.(string); ok && strings.HasPrefix(s, jsonMarker) {
				var decoded any
				if json.Unmarshal([]byte(s[len(jsonMarker):]), &decoded) == nil {
					v = decoded
				}
			}
			if booleanColumns[table][c] {
				switch n := v.(type) {
				case int64:
					v = n != 0
				case float64:
					v = n != 0
				}
			}
			// INTEGER columns scan as int64, but handlers uniformly
			// assert float64 (JSON-decoded shape) — normalize so version
			// computations over DB rows don't silently collapse to 0/1.
			if n, ok := v.(int64); ok {
				v = float64(n)
			}
			doc[c] = v
		}
		out = append(out, doc)
	}
	return out, rows.Err()
}

func timeNowUTC() string {
	return timeNowUTCString()
}

func timeNowUTCString() string {
	return time.Now().UTC().Format("2006-01-02T15:04:05.000Z")
}

// NowUTCString is the exported form used by handlers building timestamps.
func NowUTCString() string { return timeNowUTCString() }
