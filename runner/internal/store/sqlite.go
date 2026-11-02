package store

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"path/filepath"
	"strings"
	"time"

	_ "modernc.org/sqlite"
)

type Store struct {
	db *sql.DB
}

type Row struct {
	RunID      string
	StepID     string
	Status     string
	Kind       string
	Attempts   int
	Detail     string
	StartedAt  string
	FinishedAt string
}

// Claim is the decision for one step.
// Run is false only when a SUCCESS row is already stored.
// STARTED means the previous attempt never wrote SUCCESS or FAILED,
// so the action can run again.
type Claim struct {
	Run        bool
	Attempts   int
	Status     string
	Detail     string
	StartedAt  string
	FinishedAt string
}

func Open(path string) (*Store, error) {
	abs, err := filepath.Abs(path)
	if err != nil {
		return nil, err
	}
	slash := strings.ReplaceAll(filepath.ToSlash(abs), " ", "%20")
	dsn := "file:" + slash + "?_pragma=busy_timeout(5000)&_txlock=immediate"
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(8)
	db.SetMaxIdleConns(8)
	if err := db.Ping(); err != nil {
		db.Close()
		return nil, err
	}
	if _, err := db.Exec(`PRAGMA journal_mode=WAL`); err != nil {
		db.Close()
		return nil, err
	}
	_, err = db.Exec(`
		CREATE TABLE IF NOT EXISTS step_result (
			run_id      TEXT NOT NULL,
			step_id     TEXT NOT NULL,
			status      TEXT NOT NULL,
			kind        TEXT NOT NULL,
			attempts    INTEGER NOT NULL,
			detail      TEXT NOT NULL,
			started_at  TEXT NOT NULL,
			finished_at TEXT NOT NULL,
			PRIMARY KEY (run_id, step_id)
		)`)
	if err != nil {
		db.Close()
		return nil, err
	}
	return &Store{db: db}, nil
}

func (s *Store) Close() error {
	return s.db.Close()
}

func (s *Store) Claim(ctx context.Context, runID, stepID, kind string) (Claim, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return Claim{}, err
	}
	defer tx.Rollback()

	var row Row
	err = tx.QueryRowContext(ctx, `
		SELECT status, kind, attempts, detail, started_at, finished_at
		FROM step_result WHERE run_id = ? AND step_id = ?`, runID, stepID).
		Scan(&row.Status, &row.Kind, &row.Attempts, &row.Detail, &row.StartedAt, &row.FinishedAt)
	if errors.Is(err, sql.ErrNoRows) {
		started := now()
		_, err = tx.ExecContext(ctx, `
			INSERT INTO step_result (run_id, step_id, status, kind, attempts, detail, started_at, finished_at)
			VALUES (?, ?, 'STARTED', ?, 1, '', ?, '')`, runID, stepID, kind, started)
		if err != nil {
			return Claim{}, err
		}
		if err := tx.Commit(); err != nil {
			return Claim{}, err
		}
		return Claim{Run: true, Attempts: 1, StartedAt: started}, nil
	}
	if err != nil {
		return Claim{}, err
	}
	if row.Status == "SUCCESS" {
		if err := tx.Commit(); err != nil {
			return Claim{}, err
		}
		return Claim{
			Run:        false,
			Attempts:   row.Attempts,
			Status:     row.Status,
			Detail:     row.Detail,
			StartedAt:  row.StartedAt,
			FinishedAt: row.FinishedAt,
		}, nil
	}

	attempts := row.Attempts + 1
	started := now()
	_, err = tx.ExecContext(ctx, `
		UPDATE step_result
		SET status = 'STARTED', kind = ?, attempts = ?, detail = '', started_at = ?, finished_at = ''
		WHERE run_id = ? AND step_id = ?`, kind, attempts, started, runID, stepID)
	if err != nil {
		return Claim{}, err
	}
	if err := tx.Commit(); err != nil {
		return Claim{}, err
	}
	return Claim{Run: true, Attempts: attempts, StartedAt: started}, nil
}

func (s *Store) Finish(ctx context.Context, runID, stepID, status, detail string, finished time.Time) error {
	res, err := s.db.ExecContext(ctx, `
		UPDATE step_result SET status = ?, detail = ?, finished_at = ?
		WHERE run_id = ? AND step_id = ?`, status, detail, finished.UTC().Format(time.RFC3339), runID, stepID)
	if err != nil {
		return err
	}
	n, err := res.RowsAffected()
	if err != nil {
		return err
	}
	if n != 1 {
		return fmt.Errorf("no row for %s/%s", runID, stepID)
	}
	return nil
}

func (s *Store) List(ctx context.Context, runID string) ([]Row, error) {
	rows, err := s.db.QueryContext(ctx, `
		SELECT run_id, step_id, status, kind, attempts, detail, started_at, finished_at
		FROM step_result WHERE run_id = ? ORDER BY step_id`, runID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Row
	for rows.Next() {
		var row Row
		if err := rows.Scan(&row.RunID, &row.StepID, &row.Status, &row.Kind, &row.Attempts, &row.Detail, &row.StartedAt, &row.FinishedAt); err != nil {
			return nil, err
		}
		out = append(out, row)
	}
	return out, rows.Err()
}

func now() string {
	return time.Now().UTC().Format(time.RFC3339)
}
