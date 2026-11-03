package stepgate;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class CriticalPathTest {
    @Test
    void demoChainIsTestThenPackage() {
        Graph graph = Graph.of(Workflow.parse("""
                {
                  "runId": "demo-1",
                  "steps": [
                    {"id": "lint", "kind": "sleep", "sleepMs": 200, "timeoutMs": 2000, "expectedMs": 1000, "dependsOn": []},
                    {"id": "test", "kind": "sleep", "sleepMs": 200, "timeoutMs": 2000, "expectedMs": 5000, "dependsOn": []},
                    {"id": "package", "kind": "http", "method": "GET", "url": "http://127.0.0.1:9/nowhere", "timeoutMs": 2000, "expectedMs": 2000, "dependsOn": ["lint", "test"]}
                  ]
                }
                """).steps);
        CriticalPath path = CriticalPath.compute(graph);
        assertEquals(7000, path.ms);
        assertEquals(java.util.List.of("test", "package"), path.chain);
    }

    @Test
    void equalBranchesPickTheEarlierId() {
        Graph graph = Graph.of(Workflow.parse("""
                {
                  "runId": "tie",
                  "steps": [
                    {"id": "test", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 4000, "dependsOn": []},
                    {"id": "lint", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 4000, "dependsOn": []},
                    {"id": "package", "kind": "sleep", "sleepMs": 1, "timeoutMs": 1000, "expectedMs": 1000, "dependsOn": ["test", "lint"]}
                  ]
                }
                """).steps);
        CriticalPath path = CriticalPath.compute(graph);
        assertEquals(5000, path.ms);
        assertEquals(java.util.List.of("lint", "package"), path.chain);
    }
}
