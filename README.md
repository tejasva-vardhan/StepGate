# StepGate

StepGate runs workflows with dependent steps on one machine. The Java planner
reads a workflow JSON file and sends ready steps in waves. The Go runner
executes HTTP requests, sleeps, or explicit failures with a fixed-size worker
pool and saves results in SQLite.

## Quick start

Requires JDK 21 or later, Maven, and Go 1.23 or later.

From the repository root, start the runner in one terminal.

```sh
cd runner
go run ./cmd/runner
```

The runner listens on `127.0.0.1:8080` and creates `runner.db` in the
`runner` directory by default.

In another terminal, run these commands from the repository root.

```sh
mvn -q -f planner/pom.xml -DskipTests package
java -jar planner/target/planner.jar examples/demo.json
```

The planner prints the results and writes `report.json` in the current directory.
Run the same Java command twice against the same database to see how retries
work on a fresh database.

| Step | First run | Second run with the same `runId` |
| --- | --- | --- |
| `lint` and `test` | Both succeed in the first wave. | Both return their stored results with `repeated: true` and `attempts: 1`. |
| `package` | Fails in the second wave because the demo targets a closed local port. | Runs again and reports `attempts: 2`. |

Both runs exit with status 1 because `package` fails.

## Tests

Run these commands from the repository root.

```sh
mvn -f planner/pom.xml test
(cd runner && go test ./...)
```

## What to be able to explain

A cycle is rejected in `Graph.java`. The runner is not called.

`Planner.java` sends a wave, then skips every step that was waiting on a failure, including a step that was only waiting on a skipped step. A step that does not depend on the failure still runs.

`sqlite.go` is the part that makes a second run different from the first. `SUCCESS` is returned as stored. `FAILED` runs again. `STARTED` means the process died after writing the row and before the final status, so that action can run again. A stored success is not repeated. This is not exactly-once.

`expectedMs` is not a timer. `CriticalPath.java` uses it for the slowest chain. In the demo that chain is `test` then `package`, 7000 ms. If two branches are equal, the earlier id wins, so the answer does not change between runs.

`pool.go` is a fixed set of goroutines reading one channel. A wave of ten steps still has at most `STEPGATE_POOL` of them running.

`Json.java` exists because the JDK still has no JSON parser and these two payloads are small. The graph fields stay in Java. Go never sees `dependsOn`.
