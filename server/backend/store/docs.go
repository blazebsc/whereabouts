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
	Method    string // equal, notEqual, lessThan, lessThanEqual, greaterThan, greaterThanEqual, isNull, isNotNull, or, orderDesc, orderAsc, limit
	Attribute string
	Values    []any
	Queries   []Query // nested sub-queries for Method == "or"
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

type sqlQuerier interface {
	Exec(query string, args ...any) (sql.Result, error)
	Query(query string, args ...any) (*sql.Rows, error)
}

// Register caches a table's columns (from PRAGMA table_info at boot, or on
// first use). Unknown tables get registered as empty and learned lazily.
func (r *DocRegistry) Register(db sqlQuerier, table string) error {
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
	return docCreate(d.DB, d.Registry, table, docID, data)
}

func (d *DocStore) Get(table, docID string) (map[string]any, error) {
	return docGet(d.DB, d.Registry, table, docID)
}

func (d *DocStore) List(table string, queries []Query) ([]map[string]any, error) {
	return docList(d.DB, d.Registry, table, queries)
}

func (d *DocStore) Update(table, docID string, data map[string]any) (map[string]any, error) {
	return docUpdate(d.DB, d.Registry, table, docID, data)
}

func (d *DocStore) Delete(table, docID string) error {
	return docDelete(d.DB, table, docID)
}

// Transaction runs fn inside one SQLite transaction. Doc operations on the
// Tx run on the transaction; any error returned by fn rolls everything back.
func (d *DocStore) Transaction(fn func(tx *Tx) error) error {
	sqlTx, err := d.DB.Begin()
	if err != nil {
		return err
	}
	t := &Tx{tx: sqlTx, reg: d.Registry}
	if err := fn(t); err != nil {
		_ = sqlTx.Rollback()
		return err
	}
	return sqlTx.Commit()
}

// Tx is the transactional view of DocStore handed to Transaction callbacks.
type Tx struct {
	tx  *sql.Tx
	reg *DocRegistry
}

func (t *Tx) Create(table, docID string, data map[string]any) (map[string]any, error) {
	return docCreate(t.tx, t.reg, table, docID, data)
}

func (t *Tx) Get(table, docID string) (map[string]any, error) {
	return docGet(t.tx, t.reg, table, docID)
}

func (t *Tx) List(table string, queries []Query) ([]map[string]any, error) {
	return docList(t.tx, t.reg, table, queries)
}

func (t *Tx) Update(table, docID string, data map[string]any) (map[string]any, error) {
	return docUpdate(t.tx, t.reg, table, docID, data)
}

func (t *Tx) Delete(table, docID string) error {
	return docDelete(t.tx, table, docID)
}

// Exec runs a raw SQL statement inside the transaction.
func (t *Tx) Exec(query string, args ...any) (sql.Result, error) {
	return t.tx.Exec(query, args...)
}

func docCreate(ex sqlQuerier, reg *DocRegistry, table, docID string, data map[string]any) (map[string]any, error) {
	if err := reg.Register(ex, table); err != nil {
		return nil, err
	}
	if docID == "" {
		docID = NewID()
	}
	cols, vals, err := reg.FilterData(table, data)
	if err != nil {
		return nil, err
	}
	if rc, _ := reg.Columns(table); len(rc) == 0 {
		slog.Error("registry empty for table", "table", table)
	}
	cols = append(cols, "$id", "$createdAt", "$updatedAt")
	vals = append(vals, docID, timeNowUTC(), timeNowUTC())

	ph := make([]string, len(cols))
	for i := range ph {
		ph[i] = "?"
	}
	q := `INSERT INTO "` + table + `" (` + quoteCols(cols) + `) VALUES (` + strings.Join(ph, ",") + `)`
	if _, err := ex.Exec(q, vals...); err != nil {
		if strings.Contains(err.Error(), "UNIQUE constraint") {
			return nil, ErrDuplicate
		}
		return nil, fmt.Errorf("insert into %s (cols=%v): %w", table, cols, err)
	}
	return docGet(ex, reg, table, docID)
}

var ErrNotFound = fmt.Errorf("document not found")

func docGet(ex sqlQuerier, reg *DocRegistry, table, docID string) (map[string]any, error) {
	if err := reg.Register(ex, table); err != nil {
		return nil, err
	}
	rows, err := ex.Query(`SELECT * FROM "`+table+`" WHERE "$id" = ?`, docID)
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

func docList(ex sqlQuerier, reg *DocRegistry, table string, queries []Query) ([]map[string]any, error) {
	if err := reg.Register(ex, table); err != nil {
		return nil, err
	}
	_, ok := reg.Columns(table)
	if !ok {
		return nil, fmt.Errorf("unknown table %q", table)
	}
	where, args, order, limit := buildWhere(table, queries, reg)
	q := `SELECT * FROM "` + table + `"` + where + order
	if limit > 0 {
		q += fmt.Sprintf(" LIMIT %d", limit)
	}
	rows, err := ex.Query(q, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanRows(rows, table)
}

func docUpdate(ex sqlQuerier, reg *DocRegistry, table, docID string, data map[string]any) (map[string]any, error) {
	if err := reg.Register(ex, table); err != nil {
		return nil, err
	}
	cols, vals, err := reg.FilterData(table, data)
	if err != nil {
		return nil, err
	}
	if len(cols) == 0 {
		return docGet(ex, reg, table, docID)
	}
	sets := make([]string, len(cols))
	for i, c := range cols {
		sets[i] = `"` + c + `" = ?`
	}
	cols = append(cols, "$updatedAt")
	vals = append(vals, timeNowUTC())
	vals = append(vals, docID)
	q := `UPDATE "` + table + `" SET ` + strings.Join(sets, ", ") + `, "$updatedAt" = ? WHERE "$id" = ?`
	if _, err := ex.Exec(q, vals...); err != nil {
		return nil, err
	}
	return docGet(ex, reg, table, docID)
}

func docDelete(ex sqlQuerier, table, docID string) error {
	_, err := ex.Exec(`DELETE FROM "`+table+`" WHERE "$id" = ?`, docID)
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
		switch q.Method {
		case "limit":
			if len(q.Values) > 0 {
				// wire values arrive as JSON float64; internal callers pass int
				switch n := q.Values[0].(type) {
				case int:
					limit = n
				case float64:
					limit = int(n)
				case int64:
					limit = int(n)
				}
			}
			continue
		case "orderDesc", "orderAsc":
			if _, ok := cols[q.Attribute]; !ok {
				continue
			}
			dir := " ASC"
			if q.Method == "orderDesc" {
				dir = " DESC"
			}
			order = ` ORDER BY "` + q.Attribute + `"` + dir
			continue
		}
		clause, cargs := queryClause(q, cols)
		if clause != "" {
			clauses = append(clauses, clause)
			args = append(args, cargs...)
		}
	}
	where := ""
	if len(clauses) > 0 {
		where = " WHERE " + strings.Join(clauses, " AND ")
	}
	return where, args, order, limit
}

// queryClause renders one filter query to a SQL fragment. Only registered
// columns are referenced. Returns "" for queries that must not filter
// (unknown attribute/method), which keeps unknown-client queries harmless
// rather than 500s. OR queries recurse: the client sends
// {"method":"or","values":[{...},{...}]} — nested in Query.Queries, or in
// legacy Values as []any of map[string]any.
func queryClause(q Query, cols map[string]string) (string, []any) {
	if q.Method == "or" {
		subs := q.Queries
		if len(subs) == 0 {
			for _, v := range q.Values {
				if m, ok := v.(map[string]any); ok {
					if sub, ok := queryFromMap(m); ok {
						subs = append(subs, sub)
					}
				}
			}
		}
		var parts []string
		var args []any
		for _, sub := range subs {
			if c, a := queryClause(sub, cols); c != "" {
				parts = append(parts, c)
				args = append(args, a...)
			}
		}
		if len(parts) == 0 {
			return "", nil
		}
		return "(" + strings.Join(parts, " OR ") + ")", args
	}
	if _, ok := cols[q.Attribute]; !ok {
		return "", nil
	}
	col := `"` + q.Attribute + `"`
	switch q.Method {
	case "equal", "notEqual":
		// Clients pass a list value for membership: values is then a nested
		// array ([[a, b]]). Appwrite flattens that; do the same here.
		vals := flattenValues(q.Values)
		if len(vals) == 0 {
			if q.Method == "equal" {
				return "1 = 0", nil
			}
			return "", nil
		}
		ph := make([]string, len(vals))
		for i := range vals {
			ph[i] = "?"
		}
		op := " IN ("
		if q.Method == "notEqual" {
			op = " NOT IN ("
		}
		return col + op + strings.Join(ph, ",") + ")", vals
	case "lessThan", "lessThanEqual", "greaterThan", "greaterThanEqual":
		if len(q.Values) == 0 {
			return "", nil
		}
		op := map[string]string{
			"lessThan": "<", "lessThanEqual": "<=",
			"greaterThan": ">", "greaterThanEqual": ">=",
		}[q.Method]
		return col + " " + op + " ?", []any{q.Values[0]}
	case "isNull":
		return col + " IS NULL", nil
	case "isNotNull":
		return col + " IS NOT NULL", nil
	}
	return "", nil
}

// flattenValues expands one level of nested value lists (and []string)
// into a flat argument list, preserving scalars.
func flattenValues(values []any) []any {
	out := make([]any, 0, len(values))
	for _, v := range values {
		switch vv := v.(type) {
		case []any:
			out = append(out, flattenValues(vv)...)
		case []string:
			for _, s := range vv {
				out = append(out, s)
			}
		default:
			out = append(out, v)
		}
	}
	return out
}

// queryFromMap converts a decoded wire query object
// ({"method":...,"attribute":...,"values":[...]}) into a Query.
func queryFromMap(m map[string]any) (Query, bool) {
	method, _ := m["method"].(string)
	if method == "" {
		return Query{}, false
	}
	q := Query{Method: method}
	if a, ok := m["attribute"].(string); ok {
		q.Attribute = a
	}
	vals, _ := m["values"].([]any)
	q.Values = vals
	if method == "or" {
		for _, v := range vals {
			if sub, ok := v.(map[string]any); ok {
				if sq, ok := queryFromMap(sub); ok {
					q.Queries = append(q.Queries, sq)
				}
			}
		}
	}
	return q, true
}

// QueryFromMap exposes queryFromMap for the httpapi query parser.
func QueryFromMap(m map[string]any) (Query, bool) { return queryFromMap(m) }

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
