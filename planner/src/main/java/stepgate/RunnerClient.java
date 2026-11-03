package stepgate;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

interface RunnerClient {
    List<StepResult> runWave(String runId, List<Workflow.Step> steps) throws IOException;
}

record StepResult(String id, String status, int attempts, boolean repeated, String detail) {}

final class HttpRunnerClient implements RunnerClient {
    private final HttpClient http = HttpClient.newBuilder().build();
    private final URI waves;

    HttpRunnerClient(String baseUrl) {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.waves = URI.create(base + "/v1/waves");
    }

    @Override
    public List<StepResult> runWave(String runId, List<Workflow.Step> steps) throws IOException {
        long budgetMs = 5_000;
        for (Workflow.Step step : steps) {
            if (step.timeoutMs() > 0) {
                budgetMs += step.timeoutMs();
            }
        }
        HttpRequest request = HttpRequest.newBuilder(waves)
                .timeout(Duration.ofMillis(budgetMs))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body(runId, steps)))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("runner unreachable");
        } catch (IOException e) {
            throw new IOException("runner unreachable");
        }
        if (response.statusCode() != 200) {
            throw new IOException("runner error: " + response.statusCode() + " " + response.body().trim());
        }
        return parseResults(response.body(), steps);
    }

    static String body(String runId, List<Workflow.Step> steps) {
        StringBuilder out = new StringBuilder();
        out.append("{\"runId\":").append(Json.quote(runId)).append(",\"steps\":[");
        for (int n = 0; n < steps.size(); n++) {
            if (n > 0) {
                out.append(',');
            }
            out.append(stepJson(steps.get(n)));
        }
        out.append("]}");
        return out.toString();
    }

    private static String stepJson(Workflow.Step step) {
        StringBuilder out = new StringBuilder();
        out.append("{\"id\":").append(Json.quote(step.id()));
        out.append(",\"kind\":").append(Json.quote(step.kind()));
        switch (step.kind()) {
            case "http" -> {
                out.append(",\"method\":").append(Json.quote(step.method()));
                out.append(",\"url\":").append(Json.quote(step.url()));
                out.append(",\"timeoutMs\":").append(step.timeoutMs());
            }
            case "sleep" -> {
                out.append(",\"sleepMs\":").append(step.sleepMs());
                out.append(",\"timeoutMs\":").append(step.timeoutMs());
            }
            case "fail" -> out.append(",\"message\":").append(Json.quote(step.message()));
            default -> throw new IllegalArgumentException(step.kind());
        }
        out.append('}');
        return out.toString();
    }

    private static List<StepResult> parseResults(String json, List<Workflow.Step> sent) throws IOException {
        Object raw;
        try {
            raw = Json.read(json);
        } catch (IllegalArgumentException e) {
            throw new IOException("runner error: bad json");
        }
        if (!(raw instanceof Map<?, ?> root) || !(root.get("results") instanceof List<?> list)) {
            throw new IOException("runner error: missing results");
        }
        if (list.size() != sent.size()) {
            throw new IOException("runner error: wrong number of results");
        }
        List<StepResult> parsed = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> fields)) {
                throw new IOException("runner error: bad result");
            }
            parsed.add(one(fields));
        }
        List<StepResult> ordered = new ArrayList<>();
        for (Workflow.Step step : sent) {
            StepResult found = null;
            for (StepResult result : parsed) {
                if (result.id().equals(step.id())) {
                    found = result;
                    break;
                }
            }
            if (found == null) {
                throw new IOException("runner error: omitted " + step.id());
            }
            ordered.add(found);
        }
        return ordered;
    }

    private static StepResult one(Map<?, ?> fields) throws IOException {
        if (!(fields.get("id") instanceof String id) || id.isEmpty()) {
            throw new IOException("runner error: result missing id");
        }
        if (!(fields.get("status") instanceof String status)
                || !(status.equals("SUCCESS") || status.equals("FAILED"))) {
            throw new IOException("runner error: bad status for " + id);
        }
        if (!(fields.get("attempts") instanceof Long attempts)
                || attempts < 1
                || attempts > Integer.MAX_VALUE) {
            throw new IOException("runner error: bad attempts for " + id);
        }
        boolean repeated = false;
        if (fields.containsKey("repeated")) {
            if (!(fields.get("repeated") instanceof Boolean flag)) {
                throw new IOException("runner error: bad repeated flag for " + id);
            }
            repeated = flag;
        }
        String detail = "";
        if (fields.containsKey("detail") && fields.get("detail") != null) {
            if (!(fields.get("detail") instanceof String text)) {
                throw new IOException("runner error: bad detail for " + id);
            }
            detail = text;
        }
        return new StepResult(id, status, attempts.intValue(), repeated, detail);
    }
}
