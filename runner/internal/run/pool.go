package run

// Do runs fn for each index in 0..n-1.
// At most workers of those calls are inside fn at the same time.
func Do(workers, n int, fn func(i int)) {
	if workers < 1 {
		panic("workers < 1")
	}
	if n == 0 {
		return
	}
	if workers > n {
		workers = n
	}
	jobs := make(chan int)
	done := make(chan struct{})
	for w := 0; w < workers; w++ {
		go func() {
			for i := range jobs {
				fn(i)
			}
			done <- struct{}{}
		}()
	}
	for i := 0; i < n; i++ {
		jobs <- i
	}
	close(jobs)
	for w := 0; w < workers; w++ {
		<-done
	}
}
