package com.agenticsystemdesign.incidentinvestigationagent.sources.observability;

import com.agenticsystemdesign.incidentinvestigationagent.sources.LogLine;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Loki over its HTTP API: lines in by JSON push, lines and counts out by LogQL. Streams are labelled {@code stream},
 * {@code level} and {@code realm}. Loki keeps one line per stream, timestamp and text, so lines that share a
 * millisecond get distinct nanoseconds on the way in (else identical lines would be dropped and counts would drift).
 */
class Loki {

    /** Loki's cap on lines per query (max_entries_limit_per_query); longer reads page. */
    static final int MAX_LINES = 5000;

    private final RestClient http;
    private final JsonMapper json;
    private long lastNs;

    Loki(RestClient http, JsonMapper json) {
        this.http = http;
        this.json = json;
    }

    /** Lines in time order (Loki refuses a line older than its stream's newest minus an hour). */
    void push(String realm, List<LogLine> rows) {
        Map<Map<String, String>, List<List<String>>> streams = new LinkedHashMap<>();
        long last = lastNs;
        for (LogLine r : rows) {
            long ns = nanos(r.ts());
            ns = ns <= last && last - ns < 1_000_000 ? last + 1 : ns;
            last = Math.max(last, ns);
            streams.computeIfAbsent(Map.of("stream", r.stream(), "level", r.level(), "realm", realm),
                    k -> new ArrayList<>()).add(List.of(Long.toString(ns), r.message()));
        }
        List<Object> body = streams.entrySet().stream()
                .<Object>map(s -> Map.of("stream", s.getKey(), "values", s.getValue())).toList();
        http.post().uri("/loki/api/v1/push").contentType(MediaType.APPLICATION_JSON)
                .body(json.writeValueAsBytes(Map.of("streams", body))).retrieve().toBodilessEntity();
        lastNs = last;
    }

    /**
     * {@code {stream="checkout", realm="live", level=~"(?i)WARN|WARNING"} |~ "(?i)timeout"}: a level matches any of
     * its spellings ({@code LogLevel.spellings}), and contains is case-insensitive.
     */
    static String query(String stream, List<String> levels, String contains, String realm) {
        String selector = "stream=%s, realm=%s".formatted(Prometheus.quote(stream), Prometheus.quote(realm))
                + (levels.isEmpty() ? "" : ", level=~" + Prometheus.quote("(?i)" + String.join("|", levels)));
        return "{" + selector + "}" + (contains == null ? ""
                : " |~ " + Prometheus.quote("(?i)" + contains.replaceAll("[\\\\.+*?()|\\[\\]{}^$]", "\\\\$0")));
    }

    /** Up to {@code limit} (at most {@link #MAX_LINES}) lines in {@code [startNs, endNs)}, oldest first. */
    List<LogLine> lines(String query, long startNs, long endNs, int limit) {
        JsonNode result = get("/loki/api/v1/query_range", Map.of("query", query, "start", startNs, "end", endNs,
                "limit", limit, "direction", "forward"));
        List<LogLine> lines = new ArrayList<>();
        for (JsonNode stream : result) {
            JsonNode labels = stream.path("stream");
            for (JsonNode v : stream.path("values")) {
                lines.add(new LogLine(labels.path("stream").asString(), labels.path("level").asString(),
                        instant(Long.parseLong(v.get(0).asString())), v.get(1).asString(), Map.of()));
            }
        }
        lines.sort(Comparator.comparing(LogLine::ts));
        return lines;
    }

    /** How many lines match in {@code (endNs - range, endNs]}, the range rounded up to whole milliseconds. */
    long count(String query, long startNs, long endNs) {
        long rangeMs = (endNs - startNs + 999_999) / 1_000_000;
        JsonNode result = get("/loki/api/v1/query", Map.of("query",
                "sum(count_over_time(%s [%dms]))".formatted(query, rangeMs), "time", endNs));
        return result.isEmpty() ? 0 : Math.round(Double.parseDouble(result.get(0).path("value").get(1).asString()));
    }

    static long nanos(Instant ts) {
        return ts.getEpochSecond() * 1_000_000_000L + ts.getNano();
    }

    private static Instant instant(long ns) {
        return Instant.ofEpochSecond(0, ns);
    }

    private JsonNode get(String path, Map<String, Object> params) {
        String body = http.get().uri(b -> {
            params.keySet().forEach(k -> b.queryParam(k, "{" + k + "}"));
            return b.path(path).build(params);
        }).retrieve().body(String.class);
        return json.readTree(body).path("data").path("result");
    }
}
