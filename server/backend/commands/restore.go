package commands

import (
	"context"
	"fmt"

	laravel "go.laravel.com"
	"go.laravel.com/console"

	"app/services"
)

// RestoreCommand restores the SQLite database from a backup snapshot. It is
// meant to run offline with the service stopped; the live handle is closed
// and the restored DB is migrated on the next boot.
type RestoreCommand struct{}

func (*RestoreCommand) Name() string { return "db:restore" }

func (*RestoreCommand) Description() string {
	return "Restore the database from a backup file (stop the service first)"
}

func (*RestoreCommand) Arguments() []laravel.Argument {
	return []laravel.Argument{
		{Name: "backup", Description: "Path to a backup .db file", Required: true},
	}
}

func (*RestoreCommand) Run(ctx context.Context, c *console.Console) error {
	if len(c.Args) < 1 {
		return fmt.Errorf("missing backup file path")
	}
	svc := services.From(ctx)
	safety, err := svc.Admin.RestoreBackup(c.Args[0])
	if err != nil {
		return err
	}
	c.Info("Database restored from " + c.Args[0])
	c.Line("Pre-restore snapshot: " + safety)
	c.Line("Restart the service; the restored schema is migrated on boot.")
	return nil
}
