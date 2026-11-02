package store

import (
	"context"
	"path/filepath"
	"testing"
	"time"
)

func TestSuccessIsNotReplayed(t *testing.T) {
	s := open(t)
	ctx := context.Background()
	first, err := s.Claim(ctx, "run", "lint", "sleep")
	if err != nil {
		t.Fatal(err)
	}
	if !first.Run || first.Attempts != 1 {
		t.Fatalf("first claim %+v", first)
	}
	if err := s.Finish(ctx, "run", "lint", "SUCCESS", "slept", time.Now()); err != nil {
		t.Fatal(err)
	}
	second, err := s.Claim(ctx, "run", "lint", "sleep")
	if err != nil {
		t.Fatal(err)
	}
	if second.Run {
		t.Fatal("success was claimed again")
	}
	if second.Attempts != 1 || second.Status != "SUCCESS" || second.Detail != "slept" {
		t.Fatalf("second claim %+v", second)
	}
}

func TestFailedAttemptRunsAgain(t *testing.T) {
	s := open(t)
	ctx := context.Background()
	if _, err := s.Claim(ctx, "run", "boom", "fail"); err != nil {
		t.Fatal(err)
	}
	if err := s.Finish(ctx, "run", "boom", "FAILED", "nope", time.Now()); err != nil {
		t.Fatal(err)
	}
	again, err := s.Claim(ctx, "run", "boom", "fail")
	if err != nil {
		t.Fatal(err)
	}
	if !again.Run || again.Attempts != 2 {
		t.Fatalf("retry %+v", again)
	}
}

func TestStartedAttemptRunsAgain(t *testing.T) {
	s := open(t)
	ctx := context.Background()
	first, err := s.Claim(ctx, "run", "lint", "http")
	if err != nil {
		t.Fatal(err)
	}
	if !first.Run || first.Attempts != 1 {
		t.Fatalf("first %+v", first)
	}
	// No Finish: the process died after the row was written.
	second, err := s.Claim(ctx, "run", "lint", "http")
	if err != nil {
		t.Fatal(err)
	}
	if !second.Run || second.Attempts != 2 {
		t.Fatalf("started retry %+v", second)
	}
}

func open(t *testing.T) *Store {
	t.Helper()
	s, err := Open(filepath.Join(t.TempDir(), "runner.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { s.Close() })
	return s
}
