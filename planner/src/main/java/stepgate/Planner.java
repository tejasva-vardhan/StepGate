package stepgate;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class Planner {
    record Wave(int index, List<String> stepIds) {}

    record StepReport(
            String id, String status, int attempts, boolean repeated, String detail, String reason) {}

    record Report(
            String runId,
            long criticalPathMs,
            List<String> criticalPath,
            List<Wave> waves,
            List<StepReport> steps) {

        int exitCode() {
            for (StepReport step : steps) {
                if (!step.status().equals("SUCCESS")) {
                    return 1;
                }
            }
            return 0;
        }

        String json() {
            StringBuilder out = new StringBuilder();
            out.append("{\n");
            out.append("  \"runId\": ").append(Json.quote(runId)).append(",\n");
            out.append("  \"criticalPathMs\": ").append(criticalPathMs).append(",\n");
            out.append("  \"criticalPath\": ").append(quotedList(criticalPath)).append(",\n");
            out.append("  \"waves\": ");
            writeWaves(out);
            out.append(",\n  \"steps\": ");
            writeSteps(out);
            out.append("\n}\n");
            return out.toString();
        }

        private void writeWaves(StringBuilder out) {
            if (waves.isEmpty()) {
                out.append("[]");
                return;
            }
            out.append("[\n");
            for (int n = 0; n < waves.size(); n++) {
                Wave wave = waves.get(n);
                out.append("    {\"index\": ").append(wave.index());
                out.append(", \"stepIds\": ").append(quotedList(wave.stepIds())).append('}');
                if (n + 1 < waves.size()) {
                    out.append(',');
                }
                out.append('\n');
            }
            out.append("  ]");
        }

        private void writeSteps(StringBuilder out) {
            if (steps.isEmpty()) {
                out.append("[]");
                return;
            }
            out.append("[\n");
            for (int n = 0; n < steps.size(); n++) {
                StepReport step = steps.get(n);
                out.append("    {\"id\": ").append(Json.quote(step.id()));
                out.append(", \"status\": ").append(Json.quote(step.status()));
                if (step.reason() != null) {
                    out.append(", \"reason\": ").append(Json.quote(step.reason()));
                }
                out.append(", \"attempts\": ").append(step.attempts());
                out.append(", \"repeated\": ").append(step.repeated());
                out.append(", \"detail\": ").append(Json.quote(step.detail())).append('}');
                if (n + 1 < steps.size()) {
                    out.append(',');
                }
                out.append('\n');
            }
            out.append("  ]");
        }

        private static String quotedList(List<String> values) {
            StringBuilder out = new StringBuilder();
            out.append('[');
            for (int n = 0; n < values.size(); n++) {
                if (n > 0) {
                    out.append(", ");
                }
                out.append(Json.quote(values.get(n)));
            }
            out.append(']');
            return out.toString();
        }
    }

    static final class Outcome {
        final List<String> stuck;
        final Report report;

        private Outcome(List<String> stuck, Report report) {
            this.stuck = stuck;
            this.report = report;
        }

        boolean rejected() {
            return report == null;
        }
    }

    private final RunnerClient client;

    Planner(RunnerClient client) {
        this.client = client;
    }

    Outcome run(Workflow workflow) throws IOException {
        Graph graph = Graph.of(workflow.steps);
        if (graph.cyclic()) {
            return new Outcome(graph.stuck, null);
        }
        CriticalPath path = CriticalPath.compute(graph);
        Map<String, StepReport> done = new HashMap<>();
        List<Wave> waves = new ArrayList<>();

        while (true) {
            List<Workflow.Step> ready = new ArrayList<>();
            for (Workflow.Step step : workflow.steps) {
                if (done.containsKey(step.id())) {
                    continue;
                }
                if (waitingOn(step, done)) {
                    continue;
                }
                if (allSucceeded(step, done)) {
                    ready.add(step);
                }
            }
            if (ready.isEmpty()) {
                break;
            }
            List<StepResult> results = client.runWave(workflow.runId, ready);
            List<String> ids = new ArrayList<>();
            for (Workflow.Step step : ready) {
                ids.add(step.id());
            }
            waves.add(new Wave(waves.size() + 1, List.copyOf(ids)));
            for (Workflow.Step step : ready) {
                StepResult result = null;
                for (StepResult candidate : results) {
                    if (candidate.id().equals(step.id())) {
                        result = candidate;
                        break;
                    }
                }
                if (result == null) {
                    throw new IOException("runner error: omitted " + step.id());
                }
                done.put(step.id(), new StepReport(
                        result.id(),
                        result.status(),
                        result.attempts(),
                        result.repeated(),
                        result.detail(),
                        null));
            }
        }

        boolean moved = true;
        while (moved) {
            moved = false;
            for (Workflow.Step step : workflow.steps) {
                if (done.containsKey(step.id())) {
                    continue;
                }
                String reason = skipReason(step, done);
                if (reason == null) {
                    continue;
                }
                done.put(step.id(), new StepReport(step.id(), "SKIPPED", 0, false, "", reason));
                moved = true;
            }
        }

        List<StepReport> ordered = new ArrayList<>();
        for (Workflow.Step step : workflow.steps) {
            StepReport report = done.get(step.id());
            if (report == null) {
                throw new IOException("runner error: left " + step.id() + " unresolved");
            }
            ordered.add(report);
        }
        return new Outcome(List.of(), new Report(
                workflow.runId, path.ms, path.chain, List.copyOf(waves), List.copyOf(ordered)));
    }

    private static boolean waitingOn(Workflow.Step step, Map<String, StepReport> done) {
        for (String dep : step.dependsOn()) {
            if (!done.containsKey(dep)) {
                return true;
            }
        }
        return false;
    }

    private static boolean allSucceeded(Workflow.Step step, Map<String, StepReport> done) {
        for (String dep : step.dependsOn()) {
            StepReport report = done.get(dep);
            if (report == null || !report.status().equals("SUCCESS")) {
                return false;
            }
        }
        return true;
    }

    /** First failed or skipped dependency, in the order written in the file. */
    private static String skipReason(Workflow.Step step, Map<String, StepReport> done) {
        if (step.dependsOn().isEmpty()) {
            return null;
        }
        String reason = null;
        for (String dep : step.dependsOn()) {
            StepReport report = done.get(dep);
            if (report == null) {
                return null;
            }
            if (reason == null && (report.status().equals("FAILED") || report.status().equals("SKIPPED"))) {
                reason = "upstream_failed:" + dep;
            }
        }
        return reason;
    }
}
