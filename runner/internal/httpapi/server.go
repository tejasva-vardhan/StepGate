package httpapi

import (
	"context"
	"encoding/json"
	"net/http"
	"regexp"
	"time"

	"stepgate/runner/internal/run"
	"stepgate/runner/internal/store"
)

var runIDPattern = regexp.MustCompile(`^[A-Za-z0-9._-]+$`)

type resultJSON struct {
	ID         string `json:"id"`
	Status     string `json:"status"`
	Attempts   int    `json:"attempts"`
	Repeated   bool   `json:"repeated"`
	Detail     string `json:"detail"`
	StartedAt  string `json:"startedAt"`
	FinishedAt string `json:"finishedAt"`
}

func Handler(st *store.Store, workers int) http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /health", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
	})
	mux.HandleFunc("POST /v1/waves", func(w http.ResponseWriter, r *http.Request) {
		postWave(st, workers, w, r)
	})
	mux.HandleFunc("GET /v1/runs/{runID}", func(w http.ResponseWriter, r *http.Request) {
		getRun(st, w, r)
	})
	return mux
}

func postWave(st *store.Store, workers int, w http.ResponseWriter, r *http.Request) {
	r.Body = http.MaxBytesReader(w, r.Body, 1<<20)
	var body struct {
		RunID string     `json:"runId"`
		Steps []run.Step `json:"steps"`
	}
	dec := json.NewDecoder(r.Body)
	if err := dec.Decode(&body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid json")
		return
	}
	if !runIDPattern.MatchString(body.RunID) {
		writeErr(w, http.StatusBadRequest, "bad runId")
		return
	}
	if len(body.Steps) == 0 {
		writeErr(w, http.StatusBadRequest, "steps required")
		return
	}
	seen := map[string]bool{}
	for i, step := range body.Steps {
		prepared, err := run.Prepare(step)
		if err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		if seen[prepared.ID] {
			writeErr(w, http.StatusBadRequest, "duplicate id "+prepared.ID)
			return
		}
		seen[prepared.ID] = true
		body.Steps[i] = prepared
	}

	results := make([]resultJSON, len(body.Steps))
	run.Do(workers, len(body.Steps), func(i int) {
		results[i] = one(r.Context(), st, body.RunID, body.Steps[i])
	})
	writeJSON(w, http.StatusOK, map[string]any{"results": results})
}

func one(ctx context.Context, st *store.Store, runID string, step run.Step) resultJSON {
	claim, err := st.Claim(ctx, runID, step.ID, step.Kind)
	if err != nil {
		return resultJSON{ID: step.ID, Status: "FAILED", Attempts: 1, Detail: "store: " + err.Error()}
	}
	if !claim.Run {
		return resultJSON{
			ID:         step.ID,
			Status:     claim.Status,
			Attempts:   claim.Attempts,
			Repeated:   true,
			Detail:     claim.Detail,
			StartedAt:  claim.StartedAt,
			FinishedAt: claim.FinishedAt,
		}
	}
	outcome := run.Execute(ctx, step)
	finished := time.Now().UTC()
	if err := st.Finish(ctx, runID, step.ID, outcome.Status, outcome.Detail, finished); err != nil {
		return resultJSON{
			ID:        step.ID,
			Status:    "FAILED",
			Attempts:  claim.Attempts,
			Detail:    "store: " + err.Error(),
			StartedAt: claim.StartedAt,
		}
	}
	return resultJSON{
		ID:         step.ID,
		Status:     outcome.Status,
		Attempts:   claim.Attempts,
		Repeated:   false,
		Detail:     outcome.Detail,
		StartedAt:  claim.StartedAt,
		FinishedAt: finished.Format(time.RFC3339),
	}
}

func getRun(st *store.Store, w http.ResponseWriter, r *http.Request) {
	runID := r.PathValue("runID")
	if !runIDPattern.MatchString(runID) {
		writeErr(w, http.StatusBadRequest, "bad runId")
		return
	}
	rows, err := st.List(r.Context(), runID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "store")
		return
	}
	steps := make([]resultJSON, 0, len(rows))
	for _, row := range rows {
		steps = append(steps, resultJSON{
			ID:         row.StepID,
			Status:     row.Status,
			Attempts:   row.Attempts,
			Detail:     row.Detail,
			StartedAt:  row.StartedAt,
			FinishedAt: row.FinishedAt,
		})
	}
	writeJSON(w, http.StatusOK, map[string]any{"runId": runID, "steps": steps})
}

func writeErr(w http.ResponseWriter, code int, message string) {
	writeJSON(w, code, map[string]string{"error": message})
}

func writeJSON(w http.ResponseWriter, code int, body any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(body)
}
