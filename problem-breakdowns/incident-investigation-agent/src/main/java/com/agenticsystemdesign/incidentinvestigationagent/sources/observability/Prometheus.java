package com.agenticsystemdesign.incidentinvestigationagent.sources.observability;

import com.agenticsystemdesign.incidentinvestigationagent.sources.Sample;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldRows.MetricRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Prometheus over its HTTP API: samples in as OTLP JSON gauges, raw samples out. Labels: {@code job} (the catalog's
 * metrics job, from OTLP's {@code service.name}), {@code service} (the catalog id) and {@code realm}; the series name
 * is the metric name (a gauge with no unit keeps its name).
 */
class Prometheus {

    private final RestClient http;
    private final JsonMapper json;

    Prometheus(RestClient http, JsonMapper json) {
        this.http = http;
        this.json = json;
    }

    /** One OTLP resource per job. Sent as bytes: a charset parameter on the content type is a 400. */
    void push(String realm, List<MetricRow> rows, Function<String, String> jobOf) {
        Map<String, Map<String, List<Object>>> byJob = new LinkedHashMap<>();
        for (MetricRow r : rows) {
            byJob.computeIfAbsent(jobOf.apply(r.service()), j -> new LinkedHashMap<>())
                    .computeIfAbsent(r.series(), s -> new ArrayList<>())
                    .add(Map.of("attributes", List.of(attr("realm", realm), attr("service", r.service())),
                            "timeUnixNano", Loki.nanos(r.ts()) + "", "asDouble", r.value()));
        }
        List<Object> resources = byJob.entrySet().stream().<Object>map(job -> Map.of(
                "resource", Map.of("attributes", List.of(attr("service.name", job.getKey()))),
                "scopeMetrics", List.of(Map.of("scope", Map.of("name", "marlow-world"), "metrics",
                        job.getValue().entrySet().stream().map(series -> Map.of("name", series.getKey(),
                                "gauge", Map.of("dataPoints", series.getValue()))).toList())))).toList();
        http.post().uri("/api/v1/otlp/v1/metrics").contentType(MediaType.APPLICATION_JSON)
                .body(json.writeValueAsBytes(Map.of("resourceMetrics", resources))).retrieve().toBodilessEntity();
    }

    /**
     * The stored samples of one series in {@code [from, to]}: a range selector evaluated at {@code to} (it reads
     * {@code (to - range, to]}, so the range is one millisecond longer than the window). Unlike a range query, no
     * step and no lookback: the samples come back as they were written.
     */
    List<Sample> samples(String metric, String job, String realm, Instant from, Instant to) {
        String query = "{__name__=%s, job=%s, realm=%s}[%dms]".formatted(quote(metric), quote(job), quote(realm),
                to.toEpochMilli() - from.toEpochMilli() + 1);
        String time = BigDecimal.valueOf(to.toEpochMilli(), 3).toPlainString();
        String body = http.get().uri(b -> b.path("/api/v1/query").queryParam("query", "{q}")
                .queryParam("time", "{t}").build(query, time)).retrieve().body(String.class);
        return samples(json.readTree(body));
    }

    /**
     * The finite samples of a query's answer, in time order. Prometheus writes a value as a string and may write
     * {@code NaN}, {@code +Inf} or {@code -Inf}: a graph has no point there, so they are dropped here, and a window
     * with none left reads as "no samples", never as a summary.
     */
    static List<Sample> samples(JsonNode answer) {
        List<Sample> samples = new ArrayList<>();
        for (JsonNode series : answer.path("data").path("result")) {
            for (JsonNode v : series.path("values")) {
                Double value = finite(v.get(1).asString());
                if (value != null) {
                    samples.add(new Sample(Instant.ofEpochMilli(Math.round(v.get(0).asDouble() * 1000)), value));
                }
            }
        }
        samples.sort(Comparator.comparing(Sample::ts));
        return samples;
    }

    private static Double finite(String value) {
        try {
            double d = Double.parseDouble(value);
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null; // "+Inf" and "-Inf" aren't Java's spelling
        }
    }

    /** A PromQL (and LogQL) string literal. */
    static String quote(String value) {
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    private static Map<String, Object> attr(String key, String value) {
        return Map.of("key", key, "value", Map.of("stringValue", value));
    }
}
