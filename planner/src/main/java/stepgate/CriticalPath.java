package stepgate;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class CriticalPath {
    final long ms;
    final List<String> chain;

    private CriticalPath(long ms, List<String> chain) {
        this.ms = ms;
        this.chain = chain;
    }

    /**
     * Longest chain by expectedMs. When two branches tie, the earlier id wins
     * so the same file always prints the same chain.
     */
    static CriticalPath compute(Graph graph) {
        Map<String, Long> best = new HashMap<>();
        Map<String, String> via = new HashMap<>();
        for (String id : graph.order) {
            long extra = 0;
            String chosen = null;
            for (String dep : graph.deps.get(id)) {
                long soFar = best.get(dep);
                if (chosen == null || soFar > extra || (soFar == extra && dep.compareTo(chosen) < 0)) {
                    extra = soFar;
                    chosen = dep;
                }
            }
            best.put(id, graph.byId.get(id).expectedMs() + extra);
            if (chosen != null) {
                via.put(id, chosen);
            }
        }

        String end = null;
        long top = 0;
        for (Workflow.Step step : graph.byId.values()) {
            long score = best.get(step.id());
            if (end == null || score > top || (score == top && step.id().compareTo(end) < 0)) {
                top = score;
                end = step.id();
            }
        }

        ArrayDeque<String> chain = new ArrayDeque<>();
        String cursor = end;
        while (cursor != null) {
            chain.addFirst(cursor);
            cursor = via.get(cursor);
        }
        return new CriticalPath(top, List.copyOf(chain));
    }
}
