package stepgate;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class Workflow {
    static final Pattern ID = Pattern.compile("[A-Za-z0-9._-]+");

    record Step(
            String id,
            String kind,
            String method,
            String url,
            String message,
            int sleepMs,
            int timeoutMs,
            int expectedMs,
            List<String> dependsOn) {}

    final String runId;
    final List<Step> steps;

    private Workflow(String runId, List<Step> steps) {
        this.runId = runId;
        this.steps = steps;
    }

    static Workflow parse(String text) {
        Object raw;
        try {
            raw = Json.read(text);
        } catch (IllegalArgumentException e) {
            throw rejected("invalid json");
        }
        if (!(raw instanceof Map<?, ?> root)) {
            throw rejected("workflow must be an object");
        }
        String runId = requiredString(root, "runId");
        if (!ID.matcher(runId).matches()) {
            throw rejected("bad runId");
        }
        Object stepsRaw = root.get("steps");
        if (!(stepsRaw instanceof List<?> list) || list.isEmpty()) {
            throw rejected("steps must be a non-empty array");
        }

        List<Step> steps = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> fields)) {
                throw rejected("step must be an object");
            }
            Step step = parseStep(fields);
            if (!ids.add(step.id())) {
                throw rejected("duplicate id " + step.id());
            }
            steps.add(step);
        }
        for (Step step : steps) {
            Set<String> seen = new HashSet<>();
            for (String dep : step.dependsOn()) {
                if (!seen.add(dep)) {
                    throw rejected(step.id() + " lists " + dep + " twice");
                }
                if (dep.equals(step.id())) {
                    throw rejected(step.id() + " depends on itself");
                }
                if (!ids.contains(dep)) {
                    throw rejected(step.id() + " depends on unknown id " + dep);
                }
            }
        }
        return new Workflow(runId, List.copyOf(steps));
    }

    private static Step parseStep(Map<?, ?> fields) {
        String id = requiredString(fields, "id");
        if (!ID.matcher(id).matches()) {
            throw rejected("bad id " + id);
        }
        String kind = requiredString(fields, "kind");
        if (!fields.containsKey("dependsOn")) {
            throw rejected(id + " missing dependsOn");
        }
        List<String> dependsOn = stringList(fields.get("dependsOn"), id + " dependsOn");
        int expectedMs = wholeNumber(fields, "expectedMs", true);
        String method = "";
        String url = "";
        String message = "";
        int sleepMs = 0;
        int timeoutMs = 0;

        switch (kind) {
            case "http" -> {
                url = requiredString(fields, "url");
                checkUrl(url);
                method = fields.containsKey("method") ? requiredString(fields, "method") : "GET";
                method = method.toUpperCase();
                if (!method.equals("GET") && !method.equals("POST")) {
                    throw rejected(id + " method must be GET or POST");
                }
                timeoutMs = positive(fields, "timeoutMs");
            }
            case "sleep" -> {
                sleepMs = wholeNumber(fields, "sleepMs", true);
                timeoutMs = positive(fields, "timeoutMs");
            }
            case "fail" -> message = requiredString(fields, "message");
            default -> throw rejected(id + " kind must be http, sleep, or fail");
        }
        return new Step(id, kind, method, url, message, sleepMs, timeoutMs, expectedMs, dependsOn);
    }

    private static void checkUrl(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw rejected("url must be http or https");
        }
        String scheme = uri.getScheme();
        if (scheme == null || uri.getHost() == null
                || !(scheme.equals("http") || scheme.equals("https"))) {
            throw rejected("url must be http or https");
        }
    }

    private static String requiredString(Map<?, ?> fields, String key) {
        if (!fields.containsKey(key)) {
            throw rejected("missing " + key);
        }
        Object value = fields.get(key);
        if (!(value instanceof String text) || text.isEmpty()) {
            throw rejected(key + " must be a non-empty string");
        }
        return text;
    }

    private static List<String> stringList(Object raw, String what) {
        if (!(raw instanceof List<?> list)) {
            throw rejected(what + " must be an array");
        }
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String text) || text.isEmpty()) {
                throw rejected(what + " must be strings");
            }
            out.add(text);
        }
        return List.copyOf(out);
    }

    private static int positive(Map<?, ?> fields, String key) {
        int n = wholeNumber(fields, key, true);
        if (n <= 0) {
            throw rejected(key + " must be greater than zero");
        }
        return n;
    }

    private static int wholeNumber(Map<?, ?> fields, String key, boolean required) {
        if (!fields.containsKey(key)) {
            if (required) {
                throw rejected("missing " + key);
            }
            return 0;
        }
        Object value = fields.get(key);
        if (!(value instanceof Long n) || n < 0 || n > Integer.MAX_VALUE) {
            throw rejected(key + " must be a whole number");
        }
        return n.intValue();
    }

    private static IllegalArgumentException rejected(String reason) {
        return new IllegalArgumentException("rejected: invalid workflow: " + reason);
    }
}
