package httpapi

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"

	"stepgate/runner/internal/store"
)

func TestHealth(t *testing.T) {
	h := Handler(open(t), 2)
	req := httptest.NewRequest(http.MethodGet, "/health", nil)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != 200 || !strings.Contains(rec.Body.String(), `"status":"ok"`) {
		t.Fatalf("health %d %s", rec.Code, rec.Body.String())
	}
}

func TestSecondSuccessDoesNotCallAgain(t *testing.T) {
	var hits atomic.Int32
	target := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hits.Add(1)
		w.WriteHeader(http.StatusNoContent)
	}))
	t.Cleanup(target.Close)

	h := Handler(open(t), 2)
	body := `{"runId":"run-1","steps":[{"id":"lint","kind":"http","method":"GET","url":"` + target.URL + `","timeoutMs":2000}]}`
	first := post(h, body)
	second := post(h, body)
	if hits.Load() != 1 {
		t.Fatalf("calls %d", hits.Load())
	}
	if first.Results[0].Attempts != 1 || first.Results[0].Repeated {
		t.Fatalf("first %+v", first.Results[0])
	}
	if second.Results[0].Attempts != 1 || !second.Results[0].Repeated || second.Results[0].Status != "SUCCESS" {
		t.Fatalf("second %+v", second.Results[0])
	}
}

func TestFailedAttemptRunsAgain(t *testing.T) {
	h := Handler(open(t), 2)
	body := `{"runId":"run-1","steps":[{"id":"boom","kind":"fail","message":"nope"}]}`
	first := post(h, body)
	second := post(h, body)
	if first.Results[0].Status != "FAILED" || first.Results[0].Attempts != 1 || first.Results[0].Detail != "nope" {
		t.Fatalf("first %+v", first.Results[0])
	}
	if second.Results[0].Status != "FAILED" || second.Results[0].Attempts != 2 || second.Results[0].Repeated {
		t.Fatalf("second %+v", second.Results[0])
	}
}

func TestStartedRowRunsTheAction(t *testing.T) {
	var hits atomic.Int32
	target := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hits.Add(1)
		w.WriteHeader(http.StatusOK)
	}))
	t.Cleanup(target.Close)

	db := open(t)
	if _, err := db.Claim(context.Background(), "run-1", "lint", "http"); err != nil {
		t.Fatal(err)
	}
	h := Handler(db, 2)
	body := `{"runId":"run-1","steps":[{"id":"lint","kind":"http","url":"` + target.URL + `","timeoutMs":2000}]}`
	got := post(h, body)
	if hits.Load() != 1 {
		t.Fatalf("calls %d", hits.Load())
	}
	if got.Results[0].Status != "SUCCESS" || got.Results[0].Attempts != 2 || got.Results[0].Repeated {
		t.Fatalf("result %+v", got.Results[0])
	}
	if got.Results[0].Detail != "200" {
		t.Fatalf("detail %q", got.Results[0].Detail)
	}
}

func TestSleepTimeout(t *testing.T) {
	h := Handler(open(t), 1)
	body := `{"runId":"run-1","steps":[{"id":"wait","kind":"sleep","sleepMs":2000,"timeoutMs":40}]}`
	got := post(h, body)
	if got.Results[0].Status != "FAILED" || got.Results[0].Detail != "timeout" {
		t.Fatalf("result %+v", got.Results[0])
	}
}

func TestBadKindIs400(t *testing.T) {
	h := Handler(open(t), 1)
	req := httptest.NewRequest(http.MethodPost, "/v1/waves", strings.NewReader(
		`{"runId":"run-1","steps":[{"id":"x","kind":"shell","timeoutMs":10}]}`))
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("status %d %s", rec.Code, rec.Body.String())
	}
}

type waveResponse struct {
	Results []struct {
		ID       string `json:"id"`
		Status   string `json:"status"`
		Attempts int    `json:"attempts"`
		Repeated bool   `json:"repeated"`
		Detail   string `json:"detail"`
	} `json:"results"`
}

func post(h http.Handler, body string) waveResponse {
	req := httptest.NewRequest(http.MethodPost, "/v1/waves", strings.NewReader(body))
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != 200 {
		panic(rec.Body.String())
	}
	var parsed waveResponse
	if err := json.Unmarshal(rec.Body.Bytes(), &parsed); err != nil {
		panic(err)
	}
	return parsed
}

func open(t *testing.T) *store.Store {
	t.Helper()
	db, err := store.Open(filepath.Join(t.TempDir(), "runner.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { db.Close() })
	return db
}
