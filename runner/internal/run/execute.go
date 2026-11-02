package run

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"
)

var idPattern = regexp.MustCompile(`^[A-Za-z0-9._-]+$`)

type Step struct {
	ID        string `json:"id"`
	Kind      string `json:"kind"`
	Method    string `json:"method,omitempty"`
	URL       string `json:"url,omitempty"`
	Message   string `json:"message,omitempty"`
	SleepMs   int    `json:"sleepMs,omitempty"`
	TimeoutMs int    `json:"timeoutMs,omitempty"`
}

type Outcome struct {
	Status string
	Detail string
}

func Prepare(step Step) (Step, error) {
	if !idPattern.MatchString(step.ID) {
		return step, fmt.Errorf("bad id")
	}
	switch step.Kind {
	case "http":
		if step.Method == "" {
			step.Method = "GET"
		}
		step.Method = strings.ToUpper(step.Method)
		if step.Method != "GET" && step.Method != "POST" {
			return step, fmt.Errorf("%s: method must be GET or POST", step.ID)
		}
		parsed, err := url.Parse(step.URL)
		if err != nil || parsed.Host == "" || (parsed.Scheme != "http" && parsed.Scheme != "https") {
			return step, fmt.Errorf("%s: url must be http or https", step.ID)
		}
		if step.TimeoutMs <= 0 {
			return step, fmt.Errorf("%s: timeoutMs must be greater than zero", step.ID)
		}
	case "sleep":
		if step.SleepMs < 0 {
			return step, fmt.Errorf("%s: sleepMs must be a whole number", step.ID)
		}
		if step.TimeoutMs <= 0 {
			return step, fmt.Errorf("%s: timeoutMs must be greater than zero", step.ID)
		}
	case "fail":
		if step.Message == "" {
			return step, fmt.Errorf("%s: missing message", step.ID)
		}
	default:
		return step, fmt.Errorf("%s: kind must be http, sleep, or fail", step.ID)
	}
	return step, nil
}

func Execute(ctx context.Context, step Step) Outcome {
	if step.Kind == "fail" {
		return Outcome{Status: "FAILED", Detail: step.Message}
	}
	ctx, cancel := context.WithTimeout(ctx, time.Duration(step.TimeoutMs)*time.Millisecond)
	defer cancel()
	switch step.Kind {
	case "sleep":
		timer := time.NewTimer(time.Duration(step.SleepMs) * time.Millisecond)
		defer timer.Stop()
		select {
		case <-ctx.Done():
			return failed(ctx.Err())
		case <-timer.C:
			return Outcome{Status: "SUCCESS", Detail: "slept"}
		}
	case "http":
		req, err := http.NewRequestWithContext(ctx, step.Method, step.URL, nil)
		if err != nil {
			return Outcome{Status: "FAILED", Detail: err.Error()}
		}
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			return failed(err)
		}
		defer resp.Body.Close()
		_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 1<<20))
		code := strconv.Itoa(resp.StatusCode)
		if resp.StatusCode >= 200 && resp.StatusCode < 300 {
			return Outcome{Status: "SUCCESS", Detail: code}
		}
		return Outcome{Status: "FAILED", Detail: code}
	default:
		return Outcome{Status: "FAILED", Detail: "bad kind"}
	}
}

func failed(err error) Outcome {
	if errors.Is(err, context.DeadlineExceeded) {
		return Outcome{Status: "FAILED", Detail: "timeout"}
	}
	var netErr net.Error
	if errors.As(err, &netErr) && netErr.Timeout() {
		return Outcome{Status: "FAILED", Detail: "timeout"}
	}
	if errors.Is(err, context.Canceled) {
		return Outcome{Status: "FAILED", Detail: "canceled"}
	}
	return Outcome{Status: "FAILED", Detail: err.Error()}
}
