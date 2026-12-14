package com.agenticsystemdesign.incidentinvestigationagent.world;

import com.agenticsystemdesign.incidentinvestigationagent.sources.Change;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Commit;
import com.agenticsystemdesign.incidentinvestigationagent.sources.ErrorEvent;
import com.agenticsystemdesign.incidentinvestigationagent.sources.LogLine;
import java.time.Instant;
import java.util.List;

/**
 * The rows one scenario puts into a realm, before they are written ({@link ScenarioMaterializer}): the same records
 * the sources read back, plus a metric's service and series and a file's revision.
 */
public record WorldRows(List<MetricRow> metrics, List<ErrorEvent> errors, List<LogLine> logs, List<Change> changes,
                        List<Commit> commits, List<FileRow> files) {

    public record MetricRow(String service, String series, Instant ts, double value) { }

    public record FileRow(String repo, String sha, String path, String content) { }
}
