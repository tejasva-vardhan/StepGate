package stepgate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

class WorkflowTest {
    @Test
    void acceptsAForwardDependencyAndDefaultsTheHttpMethod() {
        Workflow workflow = parseWithDependencies("[\"lint\"]");

        assertEquals(List.of("package", "lint"), workflow.steps.stream().map(Workflow.Step::id).toList());
        assertEquals(List.of("lint"), workflow.steps.get(0).dependsOn());
        assertEquals("GET", workflow.steps.get(0).method());
    }

    @Test
    void rejectsAnUnknownDependency() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> parseWithDependencies("[\"missing\"]"));
        assertEquals("rejected: invalid workflow: package depends on unknown id missing", error.getMessage());
    }

    @Test
    void rejectsADuplicateDependency() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> parseWithDependencies("[\"lint\", \"lint\"]"));
        assertEquals("rejected: invalid workflow: package lists lint twice", error.getMessage());
    }

    @Test
    void rejectsASelfDependency() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> parseWithDependencies("[\"package\"]"));
        assertEquals("rejected: invalid workflow: package depends on itself", error.getMessage());
    }

    private static Workflow parseWithDependencies(String dependencies) {
        return Workflow.parse("""
                {
                  "runId": "validation",
                  "steps": [
                    {"id": "package", "kind": "http", "url": "http://example.test/artifact", "timeoutMs": 1000,
                     "expectedMs": 2, "dependsOn": %s},
                    {"id": "lint", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1, "dependsOn": []}
                  ]
                }
                """.formatted(dependencies));
    }
}
