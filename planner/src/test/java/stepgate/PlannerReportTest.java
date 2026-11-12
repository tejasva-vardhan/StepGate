package stepgate;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class PlannerReportTest {
    @Test
    void jsonKeepsStepOutcomesSeparateFromExecutedWaves() {
        String detail = "missing \"artifact\"\nLook in C:\\build";
        Planner.Report report = new Planner.Report(
                "report-1",
                30,
                List.of("build", "publish"),
                List.of(new Planner.Wave(1, List.of("lint", "build"))),
                List.of(
                        new Planner.StepReport("lint", "SUCCESS", 1, true, "slept", null),
                        new Planner.StepReport("build", "FAILED", 2, false, detail, null),
                        new Planner.StepReport("publish", "SKIPPED", 0, false, "", "upstream_failed:build")));

        assertEquals(Map.of(
                "runId", "report-1",
                "criticalPathMs", 30L,
                "criticalPath", List.of("build", "publish"),
                "waves", List.of(Map.of("index", 1L, "stepIds", List.of("lint", "build"))),
                "steps", List.of(
                        Map.of("id", "lint", "status", "SUCCESS", "attempts", 1L,
                                "repeated", true, "detail", "slept"),
                        Map.of("id", "build", "status", "FAILED", "attempts", 2L,
                                "repeated", false, "detail", detail),
                        Map.of("id", "publish", "status", "SKIPPED", "attempts", 0L,
                                "repeated", false, "detail", "", "reason", "upstream_failed:build"))),
                Json.read(report.json()));
    }
}
