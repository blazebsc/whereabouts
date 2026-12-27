package httpapi

import "app/store"

// docOps is the document-store surface shared by *store.DocStore and
// *store.Tx so helpers can run either standalone or inside a transaction.
type docOps interface {
	Create(table, docID string, data map[string]any) (map[string]any, error)
	Get(table, docID string) (map[string]any, error)
	Update(table, docID string, data map[string]any) (map[string]any, error)
	Delete(table, docID string) error
	List(table string, queries []store.Query) ([]map[string]any, error)
}

// removeGroupMemberRows deletes everything tied to a member's membership in
// one group: the member + settings docs, their group/member keys, device
// keys, locations, history, history keys and personal group keys.
func removeGroupMemberRows(ex docOps, groupID, memberUserID, memberDocID string) error {
	if memberDocID != "" {
		if err := ex.Delete("group_members", memberDocID); err != nil {
			return err
		}
		_ = ex.Delete("group_settings", memberDocID)
	}
	specs := []struct{ table, attr string }{
		{"group_keys", "memberUserId"},
		{"group_member_keys", "ownerUserId"},
		{"group_device_keys", "ownerUserId"},
		{"group_device_keys", "memberUserId"},
		{"locations", "ownerUserId"},
		{"group_history", "memberUserId"},
		{"group_history_keys", "memberUserId"},
		{"personal_group_keys", "ownerUserId"},
	}
	for _, spec := range specs {
		rows, err := ex.List(spec.table, []store.Query{
			{Method: "equal", Attribute: "groupId", Values: []any{groupID}},
			{Method: "equal", Attribute: spec.attr, Values: []any{memberUserID}},
		})
		if err != nil {
			return err
		}
		for _, r := range rows {
			if id, _ := r["$id"].(string); id != "" {
				if err := ex.Delete(spec.table, id); err != nil {
					return err
				}
			}
		}
	}
	return nil
}
