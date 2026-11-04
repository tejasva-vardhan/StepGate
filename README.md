# stepgate

A local runner for a list of steps. A step can wait on other steps.

Java reads the workflow, rejects a cycle, and sends one wave at a time. Go runs that wave with a fixed pool of workers and stores the result in SQLite. Run the same file again with the same `runId` and a step that already succeeded is not executed again.

One machine. No UI, no shell commands, no queue. A step is an HTTP call, a sleep, or a forced failure.

## Run

Java 21 or newer, Maven, and Go 1.23 or newer.

Terminal 1, from `runner`:

```
go run ./cmd/runner
```

Listens on `127.0.0.1:8080`. The database file is `runner.db` in that directory. `STEPGATE_POOL` is the worker count (default 4). `STEPGATE_URL` on the Java side overrides the runner address (default `http://127.0.0.1:8080`).

Terminal 2, from `planner`:

```
mvn -q -DskipTests package
java -jar target/planner.jar ..\examples\demo.json
```

`examples/demo.json` points `package` at a closed port on purpose. The first run exits 1: `lint` and `test` succeed, `package` fails. Run the same command again. `lint` and `test` come back with `"repeated": true` and `attempts` still 1. `package` runs again because the first attempt failed, so `attempts` is 2.

`report.json` is written in the directory you started Java from.

## Tests

```
cd planner
mvn test

cd runner
go test ./...
```

## What to be able to explain

A cycle is rejected in `Graph.java`. The runner is not called.

`Planner.java` sends a wave, then skips every step that was waiting on a failure, including a step that was only waiting on a skipped step. A step that does not depend on the failure still runs.

`sqlite.go` is the part that makes a second run different from the first. `SUCCESS` is returned as stored. `FAILED` runs again. `STARTED` means the process died after writing the row and before the final status, so that action can run again. A stored success is not repeated. This is not exactly-once.

`expectedMs` is not a timer. `CriticalPath.java` uses it for the slowest chain. In the demo that chain is `test` then `package`, 7000 ms. If two branches are equal, the earlier id wins, so the answer does not change between runs.

`pool.go` is a fixed set of goroutines reading one channel. A wave of ten steps still has at most `STEPGATE_POOL` of them running.

`Json.java` exists because the JDK still has no JSON parser and these two payloads are small. The graph fields stay in Java. Go never sees `dependsOn`.
