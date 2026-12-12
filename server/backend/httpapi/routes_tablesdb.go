package httpapi

// TablesDB REST subset — the app's DocumentsApi speaks this directly
// (listRows/getRow/updateRow/deleteRow) for doc reads the function routes
// don't cover. Paths arrive as /v1/tablesdb/{db}/tables/{table}/rows...
// (the /v1 prefix is stripped by the Mux wrapper).

import (
	"encoding/json"
	"net/http"

	"app/store"
)

// parseTableQueries decodes the queries[] params — each a JSON string
// {"method":"equal","attribute":"x","values":[...]} — into store queries.
// cursorAfter is returned separately (handled against the ordered result).
func parseTableQueries(r *http.Request) (queries []store.Query, cursor string) {
	for _, raw := range r.URL.Query()["queries[]"] {
		var q struct {
			Method    string `json:"method"`
			Attribute string `json:"attribute"`
			Values    []any  `json:"values"`
		}
		if json.Unmarshal([]byte(raw), &q) != nil {
			continue
		}
		if q.Method == "cursorAfter" && len(q.Values) > 0 {
			cursor, _ = q.Values[0].(string)
			continue
		}
		queries = append(queries, store.Query{Method: q.Method, Attribute: q.Attribute, Values: q.Values})
	}
	return queries, cursor
}

func (s *Server) handleRowsList(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	table := r.PathValue("table")
	queries, cursor := parseTableQueries(r)
	docs, err := s.Docs.List(table, queries)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to list rows")
		return
	}
	docs = s.visibleRows(table, user.ID, docs)
	docs = applyCursorDocs(docs, cursor)
	if docs == nil {
		// the client's row-list parser strictly casts rows to a non-null list
		docs = []map[string]any{}
	}
	writeJSON(w, http.StatusOK, map[string]any{"total": len(docs), "rows": docs})
}

// visibleRows enforces the per-user row visibility the app's unfiltered
// listAllDocuments calls relied on document permissions for: without this,
// every authenticated user sees every row (other users' groups, keys,
// ciphertext locations). Group-scoped rows are visible to the group owner and
// its members; owned rows to their owner; the plans catalog is public.
func (s *Server) visibleRows(table, userID string, docs []map[string]any) []map[string]any {
	if table == "plans" || table == "app_config" {
		return docs // public catalogs
	}
	myGroups := map[string]bool{}
	if members, err := s.Docs.List("group_members", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{userID}},
		{Method: "limit", Values: []any{500}},
	}); err == nil {
		for _, m := range members {
			if g, _ := m["groupId"].(string); g != "" {
				myGroups[g] = true
			}
		}
	}
	if owned, err := s.Docs.List("groups", []store.Query{
		{Method: "equal", Attribute: "ownerUserId", Values: []any{userID}},
		{Method: "limit", Values: []any{500}},
	}); err == nil {
		for _, g := range owned {
			if id, _ := g["$id"].(string); id != "" {
				myGroups[id] = true
			}
		}
	}

	out := docs[:0]
	for _, d := range docs {
		owner, _ := d["ownerUserId"].(string)
		groupID, _ := d["groupId"].(string)
		member, _ := d["memberUserId"].(string)
		id, _ := d["$id"].(string)
		switch table {
		case "groups":
			if owner == userID || myGroups[id] {
				out = append(out, d)
			}
		case "group_keys":
			// readable by the member it was encrypted for and the group owner
			if member == userID || (groupID != "" && myGroups[groupID] && owner == userID) {
				out = append(out, d)
			}
		case "group_member_keys", "group_members", "group_settings",
			"group_device_keys", "locations", "places", "places_settings",
			"group_history":
			if groupID != "" && myGroups[groupID] {
				out = append(out, d)
			}
		case "push_notifications":
			// fan-out docs are scoped to one reader (Appwrite perms in the
			// original); unscoped legacy docs stay visible to everyone
			if readUserID, _ := d["readUserId"].(string); readUserID == "" || readUserID == userID {
				out = append(out, d)
			}
		default:
			// owned tables (personal_*, devices, user_keys, blocked,
			// push_notifications, privacy_zones, ...) — fall back to the
			// owner column when present, otherwise no extra filter
			if owner != "" {
				if owner == userID {
					out = append(out, d)
				}
			} else if groupID != "" {
				if myGroups[groupID] {
					out = append(out, d)
				}
			} else {
				out = append(out, d)
			}
		}
	}
	return out
}

// canAccessRow — single-row gate for get/update/delete.
func (s *Server) canAccessRow(table, userID string, doc map[string]any) bool {
	if doc == nil {
		return false
	}
	return len(s.visibleRows(table, userID, []map[string]any{doc})) == 1
}

func applyCursorDocs(docs []map[string]any, cursor string) []map[string]any {
	if cursor == "" {
		return docs
	}
	for i, d := range docs {
		if id, _ := d["$id"].(string); id == cursor {
			return docs[i+1:]
		}
	}
	return docs
}

func (s *Server) handleRowsGet(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	doc, err := s.Docs.Get(r.PathValue("table"), r.PathValue("rowId"))
	if err != nil || !s.canAccessRow(r.PathValue("table"), user.ID, doc) {
		Fail(w, http.StatusNotFound, "not_found", "Row not found")
		return
	}
	writeJSON(w, http.StatusOK, doc)
}

func (s *Server) handleRowsUpdate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		Data map[string]any `json:"data"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.Data == nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing data")
		return
	}
	table, rowID := r.PathValue("table"), r.PathValue("rowId")
	if doc, err := s.Docs.Get(table, rowID); err != nil || !s.canAccessRow(table, user.ID, doc) {
		Fail(w, http.StatusNotFound, "not_found", "Row not found")
		return
	}
	doc, err := s.Docs.Update(table, rowID, body.Data)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update row")
		return
	}
	writeJSON(w, http.StatusOK, doc)
}

func (s *Server) handleRowsDelete(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	table, rowID := r.PathValue("table"), r.PathValue("rowId")
	if doc, err := s.Docs.Get(table, rowID); err != nil || !s.canAccessRow(table, user.ID, doc) {
		Fail(w, http.StatusNotFound, "not_found", "Row not found")
		return
	}
	if err := s.Docs.Delete(table, rowID); err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Row not found")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
