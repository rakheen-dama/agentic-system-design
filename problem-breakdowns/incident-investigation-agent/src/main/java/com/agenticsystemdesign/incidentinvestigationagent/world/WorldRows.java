package com.agenticsystemdesign.incidentinvestigationagent.world;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** The rows one scenario puts into a realm, before they are written ({@link ScenarioMaterializer}). */
public record WorldRows(List<MetricRow> metrics, List<ErrorRow> errors, List<LogRow> logs, List<ChangeRow> changes,
                        List<CommitRow> commits, List<FileRow> files) {

    public record MetricRow(String service, String series, Instant ts, double value) { }

    public record ErrorRow(String project, String fingerprint, String exception, String message, String stack,
                           String release, Instant ts) { }

    public record LogRow(String stream, String level, Instant ts, String message, Map<String, String> fields) { }

    public record ChangeRow(String changeId, String kind, String service, Instant ts, String author, String summary,
                            String ref, String before, String after) { }

    public record CommitRow(String repo, String sha, String parent, Instant ts, String message, String diff) { }

    public record FileRow(String repo, String sha, String path, String content) { }
}
