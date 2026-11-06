package stepgate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class PlannerTest {
    @Test
    void cycleNeverCallsTheRunner() throws Exception {
        Script script = new Script();
        Planner.Outcome outcome = new Planner(script).run(Workflow.parse("""
                {
                  "runId": "cycle-1",
                  "steps": [
                    {"id": "build", "kind": "fail", "message": "x", "expectedMs": 1, "dependsOn": ["test"]},
                    {"id": "test", "kind": "fail", "message": "x", "expectedMs": 1, "dependsOn": ["build"]}
                  ]
                }
                """));
        assertTrue(outcome.rejected());
        assertEquals(List.of("build", "test"), outcome.stuck);
        assertEquals(0, script.calls);
    }

    @Test
    void failureSkipsTransitiveDependents() throws Exception {
        Script script = new Script().fail("a");
        Planner.Outcome outcome = new Planner(script).run(Workflow.parse("""
                {
                  "runId": "skip",
                  "steps": [
                    {"id": "a", "kind": "fail", "message": "no", "expectedMs": 1, "dependsOn": []},
                    {"id": "b", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1, "dependsOn": []},
                    {"id": "c", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1, "dependsOn": ["a"]},
                    {"id": "e", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1, "dependsOn": ["c"]}
                  ]
                }
                """));
        assertFalse(outcome.rejected());
        assertEquals(List.of(List.of("a", "b")), script.waves);
        assertEquals("FAILED", status(outcome, "a"));
        assertEquals("SUCCESS", status(outcome, "b"));
        assertEquals("SKIPPED", status(outcome, "c"));
        assertEquals("SKIPPED", status(outcome, "e"));
        assertEquals("upstream_failed:a", report(outcome, "c").reason());
        assertEquals("upstream_failed:c", report(outcome, "e").reason());
        assertEquals(1, outcome.report.exitCode());
    }

    @Test
    void stepAfterASuccessStillRunsWhenSomethingElseFailed() throws Exception {
        Script script = new Script().fail("a");
        Planner.Outcome outcome = new Planner(script).run(Workflow.parse("""
                {
                  "runId": "mixed",
                  "steps": [
                    {"id": "a", "kind": "fail", "message": "no", "expectedMs": 1, "dependsOn": []},
                    {"id": "b", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1, "dependsOn": []},
                    {"id": "c", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1, "dependsOn": ["b"]},
                    {"id": "d", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1, "dependsOn": ["b", "a"]}
                  ]
                }
                """));
        assertEquals(List.of(List.of("a", "b"), List.of("c")), script.waves);
        assertEquals("SUCCESS", status(outcome, "c"));
        assertEquals("SKIPPED", status(outcome, "d"));
        assertEquals("upstream_failed:a", report(outcome, "d").reason());
    }

    @Test
    void joinWaitsForDependenciesThatFinishInDifferentWaves() throws Exception {
        Script script = new Script();
        Planner.Outcome outcome = new Planner(script).run(Workflow.parse("""
                {
                  "runId": "join",
                  "steps": [
                    {"id": "publish", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1, "dependsOn": ["lint", "test"]},
                    {"id": "lint", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1, "dependsOn": []},
                    {"id": "build", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1, "dependsOn": []},
                    {"id": "test", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1, "dependsOn": ["build"]}
                  ]
                }
                """));

        assertEquals(List.of(List.of("lint", "build"), List.of("test"), List.of("publish")), script.waves);
        assertEquals("SUCCESS", status(outcome, "publish"));
        assertEquals(0, outcome.report.exitCode());
    }

    @Test
    void skippedStepNamesTheFirstFailedDependencyInWorkflowOrder() throws Exception {
        Script script = new Script().fail("lint").fail("test");
        Planner.Outcome outcome = new Planner(script).run(Workflow.parse("""
                {
                  "runId": "skip-order",
                  "steps": [
                    {"id": "lint", "kind": "fail", "message": "lint failed", "expectedMs": 1, "dependsOn": []},
                    {"id": "test", "kind": "fail", "message": "test failed", "expectedMs": 1, "dependsOn": []},
                    {"id": "publish", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1, "dependsOn": ["test", "lint"]}
                  ]
                }
                """));

        assertEquals(List.of(List.of("lint", "test")), script.waves);
        assertEquals("SKIPPED", status(outcome, "publish"));
        assertEquals("upstream_failed:test", report(outcome, "publish").reason());
    }

    @Test
    void secondRunSendsFinishedStepsAgainAndKeepsTheRunnersAnswer() throws Exception {
        String workflow = """
                {
                  "runId": "demo-1",
                  "steps": [
                    {"id": "lint", "kind": "sleep", "sleepMs": 200, "timeoutMs": 2000, "expectedMs": 1000, "dependsOn": []},
                    {"id": "test", "kind": "sleep", "sleepMs": 200, "timeoutMs": 2000, "expectedMs": 5000, "dependsOn": []},
                    {"id": "package", "kind": "http", "method": "GET", "url": "http://127.0.0.1:9/nowhere", "timeoutMs": 2000, "expectedMs": 2000, "dependsOn": ["lint", "test"]}
                  ]
                }
                """;
        Script again = new Script();
        again.answers.put("lint", new StepResult("lint", "SUCCESS", 1, true, "slept"));
        again.answers.put("test", new StepResult("test", "SUCCESS", 1, true, "slept"));
        again.answers.put("package", new StepResult("package", "FAILED", 2, false, "connection refused"));
        Planner.Outcome outcome = new Planner(again).run(Workflow.parse(workflow));
        assertEquals(List.of(List.of("lint", "test"), List.of("package")), again.waves);
        assertTrue(report(outcome, "lint").repeated());
        assertEquals(1, report(outcome, "lint").attempts());
        assertEquals(2, report(outcome, "package").attempts());
        assertEquals(7000, outcome.report.criticalPathMs());
        assertEquals(List.of("test", "package"), outcome.report.criticalPath());
    }

    @Test
    void waveBodyLeavesTheGraphFieldsOut() {
        Workflow.Step step = Workflow.parse("""
                {"runId":"r","steps":[
                  {"id":"lint","kind":"http","method":"GET","url":"http://127.0.0.1:9/x","timeoutMs":10,"expectedMs":1,"dependsOn":[]}
                ]}
                """).steps.get(0);
        String body = HttpRunnerClient.body("r", List.of(step));
        assertFalse(body.contains("dependsOn"));
        assertFalse(body.contains("expectedMs"));
        assertTrue(body.contains("\"kind\":\"http\""));
    }

    private static String status(Planner.Outcome outcome, String id) {
        return report(outcome, id).status();
    }

    private static Planner.StepReport report(Planner.Outcome outcome, String id) {
        for (Planner.StepReport step : outcome.report.steps()) {
            if (step.id().equals(id)) {
                return step;
            }
        }
        throw new AssertionError(id);
    }

    private static final class Script implements RunnerClient {
        final Map<String, String> failed = new HashMap<>();
        final Map<String, StepResult> answers = new HashMap<>();
        final List<List<String>> waves = new ArrayList<>();
        int calls;

        Script fail(String id) {
            failed.put(id, "FAILED");
            return this;
        }

        @Override
        public List<StepResult> runWave(String runId, List<Workflow.Step> steps) {
            calls++;
            List<String> ids = new ArrayList<>();
            List<StepResult> out = new ArrayList<>();
            for (Workflow.Step step : steps) {
                ids.add(step.id());
                StepResult scripted = answers.get(step.id());
                if (scripted != null) {
                    out.add(scripted);
                    continue;
                }
                String status = failed.getOrDefault(step.id(), "SUCCESS");
                out.add(new StepResult(step.id(), status, 1, false, status.equals("SUCCESS") ? "ok" : "no"));
            }
            waves.add(List.copyOf(ids));
            return out;
        }
    }
}
