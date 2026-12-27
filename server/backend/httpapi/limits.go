package httpapi

import (
	"net/http"

	"app/admin"
	"app/store"
)

// activePlan returns the plan new resources are checked against.
func (s *Server) activePlan() admin.PlanConfig {
	if s != nil && s.Admin != nil && s.Admin.Config != nil {
		return s.Admin.Config.ActivePlan()
	}
	return admin.DefaultPlanConfig()
}

// respondLimit writes a plan_limit_reached error when limit is enforced
// (>= 0) and count has reached it. Returns true when the request was rejected.
func respondLimit(w http.ResponseWriter, limit int64, count int, what string) bool {
	if limit >= 0 && int64(count) >= limit {
		Fail(w, http.StatusForbidden, "plan_limit_reached", "Plan limit reached: "+what)
		return true
	}
	return false
}

// countRows counts docs matching queries (0 on lookup error).
func (s *Server) countRows(table string, queries ...store.Query) int {
	rows, err := s.Docs.List(table, queries)
	if err != nil {
		return 0
	}
	return len(rows)
}
