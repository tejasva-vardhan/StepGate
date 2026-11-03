package stepgate;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Graph {
    final Map<String, Workflow.Step> byId;
    final Map<String, List<String>> deps;
    final Map<String, List<String>> children;
    final List<String> order;
    final List<String> stuck;

    private Graph(
            Map<String, Workflow.Step> byId,
            Map<String, List<String>> deps,
            Map<String, List<String>> children,
            List<String> order,
            List<String> stuck) {
        this.byId = byId;
        this.deps = deps;
        this.children = children;
        this.order = order;
        this.stuck = stuck;
    }

    boolean cyclic() {
        return !stuck.isEmpty();
    }

    static Graph of(List<Workflow.Step> steps) {
        Map<String, Workflow.Step> byId = new LinkedHashMap<>();
        Map<String, List<String>> deps = new LinkedHashMap<>();
        Map<String, List<String>> children = new LinkedHashMap<>();
        for (Workflow.Step step : steps) {
            byId.put(step.id(), step);
            deps.put(step.id(), step.dependsOn());
            children.put(step.id(), new ArrayList<>());
        }
        for (Workflow.Step step : steps) {
            for (String dep : step.dependsOn()) {
                children.get(dep).add(step.id());
            }
        }

        Map<String, Integer> indegree = new LinkedHashMap<>();
        for (Workflow.Step step : steps) {
            indegree.put(step.id(), step.dependsOn().size());
        }
        ArrayDeque<String> ready = new ArrayDeque<>();
        for (Workflow.Step step : steps) {
            if (indegree.get(step.id()) == 0) {
                ready.add(step.id());
            }
        }

        List<String> order = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        while (!ready.isEmpty()) {
            String id = ready.remove();
            order.add(id);
            seen.add(id);
            for (String child : children.get(id)) {
                int left = indegree.get(child) - 1;
                indegree.put(child, left);
                if (left == 0) {
                    ready.add(child);
                }
            }
        }

        List<String> stuck = new ArrayList<>();
        for (Workflow.Step step : steps) {
            if (!seen.contains(step.id())) {
                stuck.add(step.id());
            }
        }
        Map<String, List<String>> frozenKids = new LinkedHashMap<>();
        for (var entry : children.entrySet()) {
            frozenKids.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return new Graph(byId, deps, frozenKids, List.copyOf(order), List.copyOf(stuck));
    }
}
