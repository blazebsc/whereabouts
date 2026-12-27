package httpapi

// Shared authorization helpers for group-scoped and owned rows.

import (
	"app/store"
)

// audit records a sensitive client-side action in the admin audit trail
// when the panel is configured (the Admin struct exists even when disabled).
func (s *Server) audit(op, target, detail string) {
	if s != nil && s.Admin != nil {
		s.Admin.Audit(op, target, detail)
	}
}

// groupDoc resolves a group by raw id or by its stored doc id ("g"+raw).
func (s *Server) groupDoc(groupID string) (map[string]any, bool) {
	if groupID == "" {
		return nil, false
	}
	if d, err := s.Docs.Get("groups", groupID); err == nil {
		return d, true
	}
	if d, err := s.Docs.Get("groups", store.ToDocID("g"+groupID)); err == nil {
		return d, true
	}
	return nil, false
}

// isGroupOwner reports whether userID owns the group (raw or doc id).
func (s *Server) isGroupOwner(groupID, userID string) bool {
	d, ok := s.groupDoc(groupID)
	return ok && userID != "" && str(d, "ownerUserId") == userID
}

// isGroupMember reports whether userID belongs to the group — owner or a
// group_members row. Resolves doc ids so callers may pass either form.
func (s *Server) isGroupMember(groupID, userID string) bool {
	if groupID == "" || userID == "" {
		return false
	}
	d, ok := s.groupDoc(groupID)
	if !ok {
		return false
	}
	if str(d, "ownerUserId") == userID {
		return true
	}
	members, err := s.Docs.List("group_members", []store.Query{
		{Method: "equal", Attribute: "groupId", Values: []any{str(d, "$id")}},
		{Method: "equal", Attribute: "ownerUserId", Values: []any{userID}},
		{Method: "limit", Values: []any{1}},
	})
	return err == nil && len(members) > 0
}

// canManageGroupResource reports whether userID may modify the row: its
// owner, or the owner of the group it belongs to.
func (s *Server) canManageGroupResource(userID string, doc map[string]any) bool {
	if doc == nil || userID == "" {
		return false
	}
	if owner := str(doc, "ownerUserId"); owner == userID {
		return true
	}
	if gid := str(doc, "groupId"); gid != "" {
		return s.isGroupOwner(gid, userID)
	}
	return false
}
