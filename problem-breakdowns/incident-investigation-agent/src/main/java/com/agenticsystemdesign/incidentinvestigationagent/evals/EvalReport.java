package com.agenticsystemdesign.incidentinvestigationagent.evals;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalRecords.Run;
import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalRecords.TrialRow;
import com.agenticsystemdesign.incidentinvestigationagent.evals.ReplayGrader.Summary;
import com.agenticsystemdesign.incidentinvestigationagent.evals.Wilson.Difference;
import com.agenticsystemdesign.incidentinvestigationagent.evals.Wilson.Interval;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationVersion;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * A run's results: per version, precision (named causes, and LIKELY alone), recall, abstention and partial credit with
 * Wilson intervals, time to first update and to report, cost per investigation; each version's recall against the
 * first version's (Newcombe); every trial. The same document answers {@code GET /evals/runs/{id}} and is written to
 * {@code build/evals/<run>.json} and {@code .md} when the run ends, with the models behind each version and the date.
 */
@Component
public class EvalReport {

    public record VersionResult(String version, Map<String, String> models, Summary summary) { }

    public record Comparison(String baseline, String version, Difference recall) { }

    public record Document(String runId, String status, List<String> versions, String split, int trialsPerCase,
                           BigDecimal capUsd, BigDecimal spentUsd, Instant startedAt, Instant finishedAt,
                           String stopped, String host, List<VersionResult> results, List<Comparison> comparisons,
                           List<TrialRow> trials) { }

    private static final JsonMapper JSON = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .enable(SerializationFeature.INDENT_OUTPUT).build();

    private final EvalRecords records;
    private final AgentProperties properties;
    private final Path dir;

    EvalReport(EvalRecords records, AgentProperties properties, @Value("${agent.evals.dir:build/evals}") String dir) {
        this.records = records;
        this.properties = properties;
        this.dir = Path.of(dir);
    }

    public Optional<Document> document(String runId) {
        return records.run(runId).map(run -> {
            List<TrialRow> trials = records.trials(runId);
            List<VersionResult> results = new ArrayList<>();
            for (String v : run.versions()) {
                results.add(new VersionResult(v, models(v), ReplayGrader.summarize(trials.stream()
                        .filter(t -> t.version().equals(v) && t.grade() != null)
                        .map(t -> new ReplayGrader.Trial(t.grade(), t.knownCause(), t.firstUpdateMs(), t.reportMs(),
                                t.costUsd() == null ? 0 : t.costUsd().doubleValue(),
                                t.modelCalls() == null ? 0 : t.modelCalls()))
                        .toList())));
            }
            List<Comparison> comparisons = results.stream().skip(1).map(r -> new Comparison(
                    results.getFirst().version(), r.version(),
                    Wilson.difference(r.summary().recall(), results.getFirst().summary().recall()))).toList();
            return new Document(run.runId(), run.finishedAt() == null ? "RUNNING" : "FINISHED", run.versions(),
                    run.split() == null ? null : run.split().name(), run.trials(), run.capUsd(),
                    records.spent(runId), run.startedAt(), run.finishedAt(), run.stopped(),
                    "%s %s, %d cpus".formatted(System.getProperty("os.name"), System.getProperty("os.arch"),
                            Runtime.getRuntime().availableProcessors()),
                    results, comparisons, trials);
        });
    }

    public String json(Document d) {
        return JSON.writeValueAsString(d);
    }

    /** Writes {@code <run>.json} and {@code <run>.md}. */
    public void write(String runId) {
        Document d = document(runId).orElseThrow();
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(runId + ".json"), json(d));
            Files.writeString(dir.resolve(runId + ".md"), markdown(d));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String markdown(Document d) {
        StringBuilder md = new StringBuilder("# Eval run %s\n\n%s, split %s, %d trial(s) per case and version, "
                .formatted(d.runId(), d.finishedAt(), d.split() == null ? "(listed cases)" : d.split(),
                        d.trialsPerCase()))
                .append("cap $%.2f, spent $%.6f (shadow prices included). Host: %s.\n".formatted(d.capUsd(),
                        d.spentUsd(), d.host()));
        if (d.stopped() != null) {
            md.append("\n**Stopped early:** ").append(d.stopped()).append("\n");
        }
        md.append("\n| version | trials | precision (named) | precision (LIKELY) | recall | abstention | partial | "
                        + "first update p50 | report p50 | cost / inv | calls / inv |\n")
                .append("|---|---|---|---|---|---|---|---|---|---|---|\n");
        for (VersionResult r : d.results()) {
            Summary s = r.summary();
            md.append("| %s | %d | %s | %s | %s | %s | %d | %s | %s | $%.6f | %.1f |\n".formatted(r.version(),
                    s.trials(), rate(s.precision()), rate(s.precisionLikely()), rate(s.recall()), rate(s.abstention()),
                    s.partial(), seconds(s.medianFirstUpdateMs()), seconds(s.medianReportMs()), s.meanCostUsd(),
                    s.meanModelCalls()));
        }
        md.append("\nModels: ");
        d.results().forEach(r -> md.append("\n- `%s`: %s".formatted(r.version(), r.models())));
        for (Comparison c : d.comparisons()) {
            md.append("\n\nRecall, %s minus %s: %s".formatted(c.version(), c.baseline(), c.recall() == null ? "n/a"
                    : "%+.2f [%+.2f, %+.2f] (Newcombe, 95 %%)".formatted(c.recall().difference(), c.recall().low(),
                    c.recall().high())));
        }
        md.append("\n\n| version | case | trial | investigation | label | named | correct | partial |\n")
                .append("|---|---|---|---|---|---|---|---|\n");
        for (TrialRow t : d.trials()) {
            md.append("| %s | %s | %d | %s | %s | %s | %s | %s |\n".formatted(t.version(), t.caseId(), t.trial(),
                    t.investigationId(), t.label(), t.named() == null ? "-" : t.named(),
                    t.grade() == null ? "-" : t.grade().correct(), t.grade() == null ? "-" : t.grade().partial()));
        }
        return md.toString();
    }

    /** Role -> provider/model for a version's profile, as configured. */
    private Map<String, String> models(String version) {
        Map<String, String> models = new LinkedHashMap<>();
        var table = properties.model().profiles().get(InvestigationVersion.parse(version).profile());
        if (table != null) {
            table.forEach((role, m) -> models.put(role, m.provider() + "/" + m.model()));
        }
        return models;
    }

    private static String rate(Interval i) {
        return i.rate() == null ? "n/a (0)" : "%d/%d = %.2f [%.2f, %.2f]".formatted(i.k(), i.n(), i.rate(), i.low(),
                i.high());
    }

    private static String seconds(Long ms) {
        return ms == null ? "-" : "%.1f s".formatted(ms / 1000.0);
    }
}
