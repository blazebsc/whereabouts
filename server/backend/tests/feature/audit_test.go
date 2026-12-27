package feature_test

import "testing"

func TestDestructiveClientActionsAreAudited(t *testing.T) {
	e := newTestEnv(t)
	code, out := e.do(e.owner, "DELETE", "/v1/groups", map[string]any{"groupId": e.groupID})
	if code != 200 {
		t.Fatalf("delete group: code=%d out=%v", code, out)
	}
	var n int
	if err := e.svc.DB.QueryRow(
		`SELECT count(*) FROM admin_audit WHERE op = 'api.group.delete' AND target = ?`, e.groupID,
	).Scan(&n); err != nil {
		t.Fatal(err)
	}
	if n != 1 {
		t.Fatalf("group delete audit rows=%d want 1", n)
	}
}
