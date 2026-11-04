# stepgate

How the runner behaves. The code follows this. README.md is how you start it.

stepgate is a local job runner for one computer. You describe steps and which step must finish before another. Java decides the order. Go does the work. A step that already succeeded is not done again.

## What a run is

1. Start the Go runner. It listens on `127.0.0.1:8080` and stores results in a SQLite file.
2. Run the Java planner with one workflow JSON file.
3. Java checks the file. If two steps depend on each other in a circle, Java prints the error and exits. Go is not called.
4. Java computes the slowest chain from the durations written in the file.
5. Java sends Go one wave: every step whose dependencies already succeeded.
6. Go runs that wave with a fixed pool of workers, then returns one result per step.
7. Java skips every step that needed a failure, including steps that only needed a skipped step. Those steps are never sent to Go.
8. Java sends the next wave, until nothing runnable is left.
9. Java writes `report.json` and prints the same report.

Run the same file again with the same `runId`:

- A step already marked `SUCCESS` comes back from SQLite. The URL, sleep, or fail action does not run again.
- A step marked `FAILED` runs again.
- A step that was skipped is judged again. If the failed step now succeeds, the later step can run.

## Stack

| Piece | Choice |
|---|---|
| Planner | Java 21, Maven, JUnit 5. JDK only: `java.net.http.HttpClient`. No Spring and no other Java libraries. |
| Runner | Go 1.23 or newer. `net/http` from the standard library. |
| Database | SQLite through `modernc.org/sqlite`, so Windows does not need a C compiler. One file, `runner.db`, in the runner's working directory. |
| Your input | One JSON file. |
| Machines | One laptop. Java and Go talk over HTTP on localhost. |

Not in this build: a website, accounts, shell commands, Docker, Redis, Kafka, Postgres, Prometheus, or a second worker process.

## Workflow file

```json
{
  "runId": "demo-1",
  "steps": [
    {
      "id": "lint",
      "kind": "sleep",
      "sleepMs": 200,
      "timeoutMs": 2000,
      "expectedMs": 1000,
      "dependsOn": []
    },
    {
      "id": "test",
      "kind": "sleep",
      "sleepMs": 200,
      "timeoutMs": 2000,
      "expectedMs": 5000,
      "dependsOn": []
    },
    {
      "id": "package",
      "kind": "http",
      "method": "GET",
      "url": "http://127.0.0.1:9/nowhere",
      "timeoutMs": 2000,
      "expectedMs": 2000,
      "dependsOn": ["lint", "test"]
    }
  ]
}
```

`expectedMs` is the duration Java uses for the slowest chain. It is not a timer. Go ignores it. The real timers are `timeoutMs`, `sleepMs`, and the HTTP call.

### Fields

- `runId`: required. Letters, digits, `.`, `_`, `-` only.
- `steps`: at least one step.
- `id`: unique, same character rules as `runId`.
- `dependsOn`: list of ids in this file. An id must exist. A step cannot depend on itself.
- `kind`: `http`, `sleep`, or `fail`.
- `expectedMs`: required whole number, zero or more. Java only.
- `timeoutMs`: required for `http` and `sleep`. Whole number greater than zero.

Kind rules:

| Kind | Required fields | Result |
|---|---|---|
| `http` | `url`, `timeoutMs`. `method` is `GET` or `POST`. Missing method means `GET`. | `SUCCESS` when the response status is 200–299. Anything else, including a timeout or a connection error, is `FAILED`. `detail` is the status code or the error text. |
| `sleep` | `sleepMs` (zero or more), `timeoutMs`. | `SUCCESS` after sleeping, unless the sleep is longer than `timeoutMs`, which is `FAILED` with `detail` `timeout`. |
| `fail` | `message` (non-empty text). | Always `FAILED`. `detail` is `message`. |

Java rejects a bad file before calling Go. The printed line starts with `rejected:`. Exit code is 2. No `report.json`.

Go also checks the kind and fields on a direct POST. A bad step is HTTP 400. Go does not know the graph.

## Java planner

Java owns the graph. Go never sees `dependsOn`.

1. Parse the file into step records.
2. Build two maps: children of each step, and how many dependencies each step still needs.
3. Kahn's algorithm over the whole graph. If any step is left over, those leftover ids are a cycle. Print `rejected: cycle` and the leftover ids. Stop.
4. Longest path, using `expectedMs`:

   `best[step] = expectedMs[step] + the largest best[dependency]`

   A step with no dependencies has `best[step] = expectedMs[step]`. The critical path is the chain that produces the largest `best`. Ties break by the earlier id in alphabetical order, so the answer is stable.

5. Execution waves are separate from that check. The first wave is every step with no dependencies. Send that list to Go. From each `SUCCESS`, release children. A child joins the next wave only when every dependency is `SUCCESS`. A `FAILED` step marks its later steps `SKIPPED`, and those skipped steps mark their own later steps `SKIPPED`.

Skipped reason: `upstream_failed:<id>`, using the first failed or skipped dependency in the order written in `dependsOn`.

Unrelated failures do not block a step. If `A` fails and `B` succeeds, a step that depends only on `B` still runs.

### Exit codes

| Code | Meaning |
|---|---|
| 0 | Every step is `SUCCESS`. |
| 1 | The runner could not be reached, or any step is `FAILED` or `SKIPPED`. `report.json` is still written when the runner answered. |
| 2 | The workflow file was rejected. Go was not called. |

### Report

Written to `report.json` in the current directory. The printed text is the same JSON.

```json
{
  "runId": "demo-1",
  "criticalPathMs": 7000,
  "criticalPath": ["test", "package"],
  "waves": [
    { "index": 1, "stepIds": ["lint", "test"] },
    { "index": 2, "stepIds": ["package"] }
  ],
  "steps": [
    {
      "id": "lint",
      "status": "SUCCESS",
      "attempts": 1,
      "repeated": false,
      "detail": "slept"
    }
  ]
}
```

Waves list only steps that were sent. Skipped steps appear under `steps` and not inside `waves`.

A skipped step looks like this:

```json
{
  "id": "package",
  "status": "SKIPPED",
  "reason": "upstream_failed:test",
  "attempts": 0,
  "repeated": false,
  "detail": ""
}
```

Worked critical-path numbers, and the test must use these numbers: `lint` is 1000 ms and depends on nothing, `test` is 5000 ms and depends on nothing, `package` is 2000 ms and depends on both. The slowest chain is `test` then `package`, 7000 ms.

## Go runner

Go owns doing one wave and remembering the result.

- `GET /health` returns `{"status":"ok"}`.
- `POST /v1/waves` runs every step in the body.
- `GET /v1/runs/{runId}` returns the stored rows for that run.

Pool: `STEPGATE_POOL` workers, default 4. Values below 1 are rejected at startup. The pool is a fixed set of goroutines reading one jobs channel. Ten steps in a wave still have at most 4 running at once. The test watches an in-flight counter, not the wall clock.

Database file: `STEPGATE_DB`, default `runner.db`.

### POST /v1/waves

Request:

```json
{
  "runId": "demo-1",
  "steps": [
    {
      "id": "lint",
      "kind": "http",
      "method": "GET",
      "url": "http://127.0.0.1:9/nowhere",
      "timeoutMs": 2000
    }
  ]
}
```

Response:

```json
{
  "results": [
    {
      "id": "lint",
      "status": "FAILED",
      "attempts": 1,
      "repeated": false,
      "detail": "connection refused",
      "startedAt": "2026-12-03T08:00:00Z",
      "finishedAt": "2026-12-03T08:00:00Z"
    }
  ]
}
```

`repeated` is true only when a stored `SUCCESS` was returned and the action did not run.

### SQLite

```sql
CREATE TABLE step_result (
  run_id      TEXT NOT NULL,
  step_id     TEXT NOT NULL,
  status      TEXT NOT NULL,
  kind        TEXT NOT NULL,
  attempts    INTEGER NOT NULL,
  detail      TEXT NOT NULL,
  started_at  TEXT NOT NULL,
  finished_at TEXT NOT NULL,
  PRIMARY KEY (run_id, step_id)
);
```

`status` in the table is `STARTED`, `SUCCESS`, or `FAILED`. Java's `SKIPPED` is not stored, because Go never sees that step.

For each step, inside one SQLite transaction:

| Row found | What Go does |
|---|---|
| No row | Insert `STARTED`, `attempts = 1`, then do the work, then update to `SUCCESS` or `FAILED`. `repeated` is false. |
| `SUCCESS` | Return the stored row. Do not do the work. `repeated` is true. `attempts` stays as stored. |
| `FAILED` | Set `STARTED` and add 1 to `attempts`, then do the work again. `repeated` is false. |
| `STARTED` | The last attempt died after the row was written and before the final status. Add 1 to `attempts`, do the work again. `repeated` is false. |

The action happens after the transaction commits, so a crash in the middle leaves `STARTED`.

## The three proofs

These are features, not optional tests.

1. **Repeat.** A `SUCCESS` row for `(runId, stepId)` already exists. The second request returns that row and does not call the URL, sleep, or fail action. `attempts` does not change.
2. **Skip.** One step is `kind: fail`. Every direct and indirect dependent is `SKIPPED` and is absent from the POST body. A step that does not depend on the failure still runs.
3. **Cycle.** `build` depends on `test` and `test` depends on `build`. Java exits 2, prints `rejected: cycle`, and the HTTP client is not called.

## Known limit

If the process dies after the HTTP call, sleep, or fail action, and before the row becomes `SUCCESS` or `FAILED`, the row stays `STARTED`. The next attempt does the action again. A finished `SUCCESS` is safe. An attempt that died in the middle is not. stepgate does not claim exactly-once.

Java does not send the same step twice in one wave. Two overlapping POSTs for one `STARTED` step can both do the work. That race is outside the demo.

## Folder layout

`Json.java` is the one extra file: the JDK has no JSON parser, and the workflow plus the wave response are the only shapes it reads.

```
README.md
SPEC.md
examples/demo.json
planner/pom.xml
planner/src/main/java/stepgate/Main.java
planner/src/main/java/stepgate/Workflow.java
planner/src/main/java/stepgate/Json.java
planner/src/main/java/stepgate/Graph.java
planner/src/main/java/stepgate/CriticalPath.java
planner/src/main/java/stepgate/Planner.java
planner/src/main/java/stepgate/RunnerClient.java
planner/src/test/java/stepgate/GraphTest.java
planner/src/test/java/stepgate/CriticalPathTest.java
planner/src/test/java/stepgate/PlannerTest.java
runner/go.mod
runner/cmd/runner/main.go
runner/internal/store/sqlite.go
runner/internal/run/execute.go
runner/internal/run/pool.go
runner/internal/httpapi/server.go
runner/internal/store/sqlite_test.go
runner/internal/run/pool_test.go
runner/internal/httpapi/server_test.go
```

`PlannerTest` uses a fake client, not a live server. The fake records whether it was called and returns scripted statuses.

## Done when

- `examples/demo.json` is the lint / test / package example above, with the critical path `test`, `package`, 7000.
- Java unit tests cover cycle rejection with zero client calls, transitive skip, an unrelated step that still runs, and the 7000 ms path.
- Go tests cover a second `SUCCESS` with a call count of 1, a `FAILED` row that runs again and lands on `attempts` 2, a `STARTED` row that runs again, an in-flight count that never passes the pool size, and a timeout.
- `GET /health` returns ok.
- One manual pass: start the runner, run the demo file, run it a second time, and see `repeated: true` on the sleep steps.

## Study order

1. `Graph.java` — maps, indegree, leftover nodes on a cycle.
2. `CriticalPath.java` — the 1000 / 5000 / 2000 example by hand, then the code.
3. `Planner.java` — waves, skip, and why the fake client saw no call on a cycle.
4. `pool.go` — a fixed number of goroutines and one channel.
5. `sqlite.go` — the four row cases, and which one can run the action twice.
