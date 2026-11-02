package main

import (
	"log"
	"net/http"
	"os"
	"strconv"

	"stepgate/runner/internal/httpapi"
	"stepgate/runner/internal/store"
)

func main() {
	addr := env("STEPGATE_ADDR", "127.0.0.1:8080")
	path := env("STEPGATE_DB", "runner.db")
	workers, err := strconv.Atoi(env("STEPGATE_POOL", "4"))
	if err != nil || workers < 1 {
		log.Fatal("STEPGATE_POOL must be a number >= 1")
	}
	db, err := store.Open(path)
	if err != nil {
		log.Fatal(err)
	}
	defer db.Close()
	log.Printf("listening on %s", addr)
	log.Fatal(http.ListenAndServe(addr, httpapi.Handler(db, workers)))
}

func env(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}
