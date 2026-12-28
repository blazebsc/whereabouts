package store

import (
	"database/sql"
	"fmt"
)

func deleteGroupRows(tx *sql.Tx, groupID string) (int64, error) {
	var wiped int64
	for _, col := range []string{
		"group_members", "group_settings", "group_keys", "group_member_keys",
		"group_device_keys", "group_history", "group_history_keys",
		"personal_group_keys", "locations", "places", "places_settings",
		"privacy_zones", "location_focus", "storage_files", "sos_alerts",
	} {
		n, err := deleteWhere(tx, col, `"groupId" = ?`, groupID)
		if err != nil {
			return 0, fmt.Errorf("delete group rows %s: %w", col, err)
		}
		wiped += n
	}
	n, err := deleteWhere(tx, "groups", `"$id" = ?`, groupID)
	if err != nil {
		return 0, fmt.Errorf("delete group rows groups: %w", err)
	}
	return wiped + n, nil
}

// DeleteGroupCascade removes a group and every row that belongs to it, in
// one transaction. Returns the total number of rows deleted (including the
// group doc itself).
func DeleteGroupCascade(db *sql.DB, groupID string) (int64, error) {
	tx, err := db.Begin()
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()

	wiped, err := deleteGroupRows(tx, groupID)
	if err != nil {
		return 0, err
	}
	if err := tx.Commit(); err != nil {
		return 0, err
	}
	return wiped, nil
}

// DeleteUserCascade removes an account and every row it owns, in one
// transaction: groups the user owns (with their full cascades), rows where
// the user is a member of other groups, personal-space data, sessions, and
// finally the user row itself. Returns the total rows deleted.
func DeleteUserCascade(db *sql.DB, userID string) (int64, error) {
	tx, err := db.Begin()
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()

	var wiped int64

	// groups owned by the user go first (full cascade each)
	ownedGroups, err := tx.Query(`SELECT "$id" FROM "groups" WHERE "ownerUserId" = ?`, userID)
	if err != nil {
		return 0, fmt.Errorf("list owned groups: %w", err)
	}
	var groupIDs []string
	for ownedGroups.Next() {
		var gid string
		if err := ownedGroups.Scan(&gid); err == nil {
			groupIDs = append(groupIDs, gid)
		}
	}
	ownedGroups.Close()
	for _, gid := range groupIDs {
		n, err := deleteGroupRows(tx, gid)
		if err != nil {
			return 0, fmt.Errorf("delete user cascade group %s: %w", gid, err)
		}
		wiped += n
	}

	// rows where the user is a member (of other people's groups) or the owner
	memberScoped := []struct{ table, col string }{
		{"group_members", "ownerUserId"},
		{"group_settings", "ownerUserId"},
		{"group_keys", "memberUserId"},
		{"group_member_keys", "ownerUserId"},
		{"group_history_keys", "memberUserId"},
		{"personal_group_keys", "ownerUserId"},
		{"personal_locations", "ownerUserId"},
		{"personal_history", "ownerUserId"},
		{"personal_history_keys", "ownerUserId"},
		{"personal_ids", "ownerUserId"},
		{"personal_id_keys", "ownerUserId"},
		{"blocked", "ownerUserId"},
		{"places", "ownerUserId"},
		{"places_settings", "ownerUserId"},
		{"privacy_zones", "ownerUserId"},
		{"devices", "ownerUserId"},
		{"user_keys", "ownerUserId"},
		{"location_focus", "ownerUserId"},
		{"locations", "ownerUserId"},
		{"group_history", "memberUserId"},
		{"group_device_keys", "ownerUserId"},
		{"group_device_keys", "memberUserId"},
		{"push_notifications", "readUserId"},
		{"timed_shares", "ownerUserId"},
		{"storage_files", "ownerUserId"},
		{"sos_alerts", "ownerUserId"},
		{"sessions", "userId"},
	}
	for _, spec := range memberScoped {
		n, err := deleteWhere(tx, spec.table, `"`+spec.col+`" = ?`, userID)
		if err != nil {
			return 0, fmt.Errorf("delete user cascade %s: %w", spec.table, err)
		}
		wiped += n
	}

	n, err := deleteWhere(tx, "users", `"$id" = ?`, userID)
	if err != nil {
		return 0, fmt.Errorf("delete user cascade users: %w", err)
	}
	wiped += n

	if err := tx.Commit(); err != nil {
		return 0, err
	}
	return wiped, nil
}

func deleteWhere(tx *sql.Tx, table, where string, arg any) (int64, error) {
	res, err := tx.Exec(`DELETE FROM "`+table+`" WHERE `+where, arg)
	if err != nil {
		return 0, err
	}
	n, _ := res.RowsAffected()
	return n, nil
}
