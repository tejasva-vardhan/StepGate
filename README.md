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
Start with a fresh database and run the same Java command twice to see how
retries work.

| Step | First run | Second run with the same `runId` |
| --- | --- | --- |
| `lint` and `test` | Both succeed in the first wave. | Both return their stored results with `repeated: true` and `attempts: 1`. |
| `package` | Fails in the second wave because the demo targets a closed local port. | Runs again and reports `attempts: 2`. |

Both runs exit with status 1 because `package` fails.

## Configuration

| Variable | Read by | Default | Purpose |
| --- | --- | --- | --- |
| `STEPGATE_ADDR` | Runner | `127.0.0.1:8080` | Address to listen on. |
| `STEPGATE_DB` | Runner | `runner.db` | SQLite file, relative to the runner's working directory unless an absolute path is supplied. |
| `STEPGATE_POOL` | Runner | `4` | Maximum number of steps the runner executes concurrently in a wave. |
| `STEPGATE_URL` | Planner | `http://127.0.0.1:8080` | Base URL for the runner. |

## Scheduling and retries

The planner rejects cyclic workflows before sending any steps to the runner. It
waits for each wave to finish before sending another. A step is ready when all
its dependencies have succeeded. Failures skip their direct and indirect
dependents. Other branches can keep running.

The runner stores results by `runId` and step ID. With the same database and
`runId`, it reuses successes and retries failed actions. If the runner stops
while an action is recorded as `STARTED`, a later run can execute it again,
even if the previous attempt already produced a side effect. Use a fresh
`runId` for an independent run.

The planner estimates the critical path by adding the `expectedMs` values
along the longest dependency chain. In the demo, `test` and `package` add up
to 7,000 ms. The runner uses `timeoutMs` to limit execution time for HTTP and
sleep steps.

See [SPEC.md](SPEC.md) for the workflow format, runner API, and report fields.

## Tests

Run these commands from the repository root.

```sh
mvn -f planner/pom.xml test
(cd runner && go test ./...)
```

The planner suite checks dependency validation, wave ordering, skip reasons,
critical-path estimates, and the JSON report. Run the workflow, scheduling,
and report tests together with this command.

```sh
mvn -f planner/pom.xml -Dtest=WorkflowTest,PlannerTest,PlannerReportTest test
```

The runner suite checks the HTTP API, worker limits, and how SQLite records
successful steps and retries.
