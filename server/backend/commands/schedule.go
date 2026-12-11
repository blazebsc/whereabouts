package commands

import (
	"context"
	"log/slog"
	"time"

	"go.laravel.com/date"
	"go.laravel.com/schedule"

	"app/services"
)

// Schedule registers the nightly maintenance tasks. In production the
// scheduler runs via one cron entry invoking `schedule:run` every minute
// (see SELF_HOSTING.md); locally `laravel schedule:work` runs them.
func Schedule(ctx context.Context, s *schedule.Schedule) {
	s.Call("backup", Backup).DailyAt("03:00")
	s.Call("prune-sessions", PruneSessions).Daily()
	s.Call("prune-push-notifications", PrunePushNotifications).Daily()
}

// Backup writes a nightly database snapshot next to the DB file.
func Backup(ctx context.Context) error {
	file, err := services.From(ctx).Admin.Backup()
	if err != nil {
		return err
	}
	slog.InfoContext(ctx, "nightly backup created", "file", file)
	return nil
}

// PruneSessions deletes expired app and admin-panel sessions.
func PruneSessions(ctx context.Context) error {
	svc := services.From(ctx)
	now := date.Now(ctx)

	pruned, err := svc.Sessions.PruneExpired(now)
	if err != nil {
		return err
	}
	slog.InfoContext(ctx, "pruned expired sessions", "count", pruned)

	res, err := svc.Admin.DB.Exec(`DELETE FROM "admin_sessions" WHERE "expiry" < ?`,
		now.UTC().Format(time.RFC3339))
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n > 0 {
		slog.InfoContext(ctx, "pruned expired admin sessions", "count", n)
	}
	return nil
}

// PrunePushNotifications deletes push rows older than 7 days.
// $createdAt is stored as '%Y-%m-%dT%H:%M:%fZ' text, so the cutoff
// uses the same shape and compares lexicographically.
func PrunePushNotifications(ctx context.Context) error {
	cutoff := date.Now(ctx).AddDate(0, 0, -7).UTC().Format("2006-01-02T15:04:05.000Z")
	res, err := services.From(ctx).Admin.DB.Exec(
		`DELETE FROM "push_notifications" WHERE "$createdAt" < ?`, cutoff)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n > 0 {
		slog.InfoContext(ctx, "pruned stale push notifications", "count", n)
	}
	return nil
}
