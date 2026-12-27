package store

import (
	"path/filepath"
	"testing"
)

func TestListOrLimitAndEmptyValues(t *testing.T) {
	db, err := Open(filepath.Join(t.TempDir(), "docs.db"))
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	defer db.Close()
	ds := NewDocStore(db)

	mk := func(id, deviceID string) {
		t.Helper()
		if _, err := ds.Create("locations", id, map[string]any{
			"groupId": "g1", "deviceId": deviceID,
			"groupKeyVersion": 1, "deviceKeyVersion": 1,
		}); err != nil {
			t.Fatalf("create %s: %v", id, err)
		}
	}
	mk("loc1", "dev-a")
	mk("loc2", "dev-b")
	mk("loc3", "dev-b")

	orQ := Query{Method: "or", Queries: []Query{
		{Method: "equal", Attribute: "deviceId", Values: []any{"dev-a"}},
		{Method: "equal", Attribute: "$id", Values: []any{"loc2"}},
	}}
	rows, err := ds.List("locations", []Query{orQ})
	if err != nil {
		t.Fatalf("or list: %v", err)
	}
	if len(rows) != 2 {
		t.Fatalf("or rows=%d want 2", len(rows))
	}

	// legacy wire form: OR sub-queries arrive as map values
	legacy := Query{Method: "or", Values: []any{map[string]any{
		"method": "equal", "attribute": "deviceId", "values": []any{"dev-b"},
	}}}
	rows, err = ds.List("locations", []Query{legacy})
	if err != nil {
		t.Fatalf("legacy or list: %v", err)
	}
	if len(rows) != 2 {
		t.Fatalf("legacy or rows=%d want 2", len(rows))
	}

	// float64 limit (as decoded from JSON)
	rows, err = ds.List("locations", []Query{{Method: "limit", Values: []any{float64(1)}}})
	if err != nil {
		t.Fatalf("limit list: %v", err)
	}
	if len(rows) != 1 {
		t.Fatalf("limit rows=%d want 1", len(rows))
	}

	// nested list value (client sends [[a, b]] for membership) flattens
	rows, err = ds.List("locations", []Query{{
		Method: "equal", Attribute: "deviceId",
		Values: []any{[]any{"dev-a", "dev-b"}},
	}})
	if err != nil {
		t.Fatalf("nested equal list: %v", err)
	}
	if len(rows) != 3 {
		t.Fatalf("nested equal rows=%d want 3", len(rows))
	}

	// empty values must not panic and must not match
	rows, err = ds.List("locations", []Query{
		{Method: "equal", Attribute: "deviceId", Values: []any{}},
		{Method: "greaterThan", Attribute: "deviceId"},
	})
	if err != nil {
		t.Fatalf("empty-values list: %v", err)
	}
	if len(rows) != 0 {
		t.Fatalf("empty-values rows=%d want 0", len(rows))
	}
}
