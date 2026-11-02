package run

import (
	"sync/atomic"
	"testing"
	"time"
)

func TestPoolCapsInFlight(t *testing.T) {
	const workers = 2
	const jobs = 8
	var current atomic.Int32
	var max atomic.Int32
	started := make(chan struct{}, jobs)
	release := make(chan struct{})

	finished := make(chan struct{})
	go func() {
		Do(workers, jobs, func(int) {
			n := current.Add(1)
			for {
				seen := max.Load()
				if n <= seen || max.CompareAndSwap(seen, n) {
					break
				}
			}
			started <- struct{}{}
			<-release
			current.Add(-1)
		})
		close(finished)
	}()

	for i := 0; i < workers; i++ {
		select {
		case <-started:
		case <-time.After(2 * time.Second):
			t.Fatal("timed out waiting for workers")
		}
	}
	time.Sleep(50 * time.Millisecond)
	if got := max.Load(); got > workers {
		t.Fatalf("in flight %d, pool %d", got, workers)
	}
	if extra := len(started); extra != 0 {
		t.Fatalf("%d extra jobs entered the pool", extra)
	}
	close(release)
	select {
	case <-finished:
	case <-time.After(2 * time.Second):
		t.Fatal("pool did not finish")
	}
}
