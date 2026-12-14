package com.agenticsystemdesign.incidentinvestigationagent.sources.observability;

import com.agenticsystemdesign.incidentinvestigationagent.catalog.Catalog;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.ServiceInfo;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Change;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Commit;
import com.agenticsystemdesign.incidentinvestigationagent.sources.ErrorEvent;
import com.agenticsystemdesign.incidentinvestigationagent.sources.FakeSources;
import com.agenticsystemdesign.incidentinvestigationagent.sources.LogLevel;
import com.agenticsystemdesign.incidentinvestigationagent.sources.LogLine;
import com.agenticsystemdesign.incidentinvestigationagent.sources.LogPage;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Sample;
import com.agenticsystemdesign.incidentinvestigationagent.sources.SourceUnavailableException;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Sources;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import com.agenticsystemdesign.incidentinvestigationagent.world.SourceKind;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.web.client.RestClientException;

/**
 * The live realm's sources in observability mode: metrics from Prometheus, logs from Loki, everything else (errors,
 * changes, code) from the fake world. The same guarantees as {@link FakeSources}: the READ credential and injected
 * faults are checked first, nothing after the realm's clock is read (each query ends at it), and a system that fails
 * or times out answers {@link SourceUnavailableException}, never an empty result.
 */
class ObservabilitySources implements Sources {

    private final FakeSources fake;
    private final Prometheus prometheus;
    private final Loki loki;
    private final Catalog catalog;
    private final Realm realm;

    ObservabilitySources(FakeSources fake, Prometheus prometheus, Loki loki, Catalog catalog, Realm realm) {
        this.fake = fake;
        this.prometheus = prometheus;
        this.loki = loki;
        this.catalog = catalog;
        this.realm = realm;
    }

    @Override
    public List<Sample> metrics(String service, String metric, Instant from, Instant to) {
        Instant end = min(to, fake.open(SourceKind.METRICS));
        if (end.isBefore(from)) {
            return List.of();
        }
        String job = catalog.service(service).map(ServiceInfo::metricsJob).orElse(service);
        return ask(SourceKind.METRICS, "Prometheus", () -> prometheus.samples(metric, job, realm.id(), from, end));
    }

    /** Pages past Loki's per-query cap (oldest first) up to {@code limit}; counts only when the limit cut the read. */
    @Override
    public LogPage logs(String stream, String contains, String level, Instant from, Instant to, int limit) {
        Instant end = min(to, fake.open(SourceKind.LOGS));
        if (end.isBefore(from)) {
            return new LogPage(List.of(), 0, false);
        }
        String query = Loki.query(stream, level == null || level.isBlank() ? List.of() : LogLevel.spellings(level),
                contains == null || contains.isBlank() ? null : contains, realm.id());
        long stop = Loki.nanos(end) + 1; // Loki's end is exclusive; the window's isn't
        return ask(SourceKind.LOGS, "Loki", () -> {
            List<LogLine> lines = new ArrayList<>();
            long start = Loki.nanos(from);
            while (lines.size() < limit) {
                int want = Math.min(Loki.MAX_LINES, limit - lines.size());
                List<LogLine> page = loki.lines(query, start, stop, want);
                lines.addAll(page);
                if (page.size() < want) {
                    break;
                }
                start = Loki.nanos(page.getLast().ts()) + 1;
            }
            long total = lines.size() < limit ? lines.size()
                    : Math.max(lines.size(), loki.count(query, Loki.nanos(from), stop));
            return new LogPage(lines, total, total > lines.size());
        });
    }

    @Override
    public List<ErrorEvent> errors(String project, Instant from, Instant to) {
        return fake.errors(project, from, to);
    }

    @Override
    public List<Change> changes(String service, Instant from, Instant to) {
        return fake.changes(service, from, to);
    }

    @Override
    public Optional<Commit> commitDiff(String repo, String sha) {
        return fake.commitDiff(repo, sha);
    }

    @Override
    public Map<String, String> repoFiles(String repo, String sha) {
        return fake.repoFiles(repo, sha);
    }

    private static <T> T ask(SourceKind source, String system, Supplier<T> read) {
        try {
            return read.get();
        } catch (RestClientException e) {
            throw new SourceUnavailableException(source, system + " did not answer: " + e.getMessage());
        } catch (SourceUnavailableException e) {
            throw e;
        } catch (RuntimeException e) { // a 200 we can't read (a proxy's error page, an empty body): no data, not "none"
            throw new SourceUnavailableException(source, system + " answered something unreadable: " + e);
        }
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }
}
