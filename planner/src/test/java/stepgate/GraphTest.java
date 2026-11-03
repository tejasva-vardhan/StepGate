package stepgate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GraphTest {
    @Test
    void cycleLeavesBothStepsUnordered() {
        Graph graph = Graph.of(Workflow.parse("""
                {
                  "runId": "cycle-1",
                  "steps": [
                    {"id": "build", "kind": "fail", "message": "x", "expectedMs": 1, "dependsOn": ["test"]},
                    {"id": "test", "kind": "fail", "message": "x", "expectedMs": 1, "dependsOn": ["build"]}
                  ]
                }
                """).steps);
        assertTrue(graph.cyclic());
        assertEquals(java.util.List.of("build", "test"), graph.stuck);
    }

    @Test
    void straightLineIsNotACycle() {
        Graph graph = Graph.of(Workflow.parse("""
                {
                  "runId": "line",
                  "steps": [
                    {"id": "a", "kind": "fail", "message": "x", "expectedMs": 1, "dependsOn": []},
                    {"id": "b", "kind": "fail", "message": "x", "expectedMs": 1, "dependsOn": ["a"]}
                  ]
                }
                """).steps);
        assertFalse(graph.cyclic());
        assertEquals(java.util.List.of("a", "b"), graph.order);
    }

    @Test
    void duplicateIdIsRejected() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> Workflow.parse("""
                {
                  "runId": "dup",
                  "steps": [
                    {"id": "a", "kind": "fail", "message": "x", "expectedMs": 1, "dependsOn": []},
                    {"id": "a", "kind": "fail", "message": "y", "expectedMs": 1, "dependsOn": []}
                  ]
                }
                """));
        assertTrue(error.getMessage().startsWith("rejected: invalid workflow:"));
    }
}
