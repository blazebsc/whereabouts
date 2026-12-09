package httpapi

// Appwrite TablesDB REST subset — the app's DocumentsApi speaks this directly
// (listRows/getRow/updateRow/deleteRow) for doc reads the function routes
// don't cover. Paths arrive as /v1/tablesdb/{db}/tables/{table}/rows...
// (the /v1 prefix is stripped by the Mux wrapper).

import (
	"encoding/json"
	"net/http"

	"github.com/blazebsc/whereabouts/server/internal/store"
)

// parseAppwriteQueries decodes the queries[] params — each a JSON string
// {"method":"equal","attribute":"x","values":[...]} — into store queries.
// cursorAfter is returned separately (handled against the ordered result).
func parseAppwriteQueries(r *http.Request) (queries []store.Query, cursor string) {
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
	if _, ok := s.requireUser(w, r); !ok {
		return
	}
	table := r.PathValue("table")
	queries, cursor := parseAppwriteQueries(r)
	docs, err := s.Docs.List(table, queries)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to list rows")
		return
	}
	docs = applyCursorDocs(docs, cursor)
	if docs == nil {
		// the SDK's RowList.from strictly casts rows to a non-null list
		docs = []map[string]any{}
	}
	writeJSON(w, http.StatusOK, map[string]any{"total": len(docs), "rows": docs})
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
	if _, ok := s.requireUser(w, r); !ok {
		return
	}
	doc, err := s.Docs.Get(r.PathValue("table"), r.PathValue("rowId"))
	if err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Row not found")
		return
	}
	writeJSON(w, http.StatusOK, doc)
}

func (s *Server) handleRowsUpdate(w http.ResponseWriter, r *http.Request) {
	if _, ok := s.requireUser(w, r); !ok {
		return
	}
	var body struct {
		Data map[string]any `json:"data"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.Data == nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Missing data")
		return
	}
	doc, err := s.Docs.Update(r.PathValue("table"), r.PathValue("rowId"), body.Data)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to update row")
		return
	}
	writeJSON(w, http.StatusOK, doc)
}

func (s *Server) handleRowsDelete(w http.ResponseWriter, r *http.Request) {
	if _, ok := s.requireUser(w, r); !ok {
		return
	}
	if err := s.Docs.Delete(r.PathValue("table"), r.PathValue("rowId")); err != nil {
		Fail(w, http.StatusNotFound, "not_found", "Row not found")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
