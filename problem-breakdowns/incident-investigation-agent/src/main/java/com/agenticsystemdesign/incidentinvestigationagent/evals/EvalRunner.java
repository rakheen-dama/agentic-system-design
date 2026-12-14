package com.agenticsystemdesign.incidentinvestigationagent.evals;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalRecords.Run;
import com.agenticsystemdesign.incidentinvestigationagent.evals.Replays.ReplayAlert;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelGateway;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationVersion;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Investigations;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs versions side by side on the same cases and trials, one investigation at a time (one model resident on
 * Ollama; parallel runs would also skew latency). Level-triggered: the plan is cases x versions x trials, a trial row
 * is written with its investigation before the workflow starts, and executing a run again (after a restart) awaits
 * started trials and starts only the missing ones.
 *
 * <p>The run's cap is kept by structure: a trial starts only while the cap minus what the run has spent (and
 * reserved) still holds a whole investigation's budget, and each investigation's budget row refuses calls past its
 * own cap. Trials left unstarted are named in the report.
 */
@Component
public class EvalRunner {

    private static final Logger LOG = LoggerFactory.getLogger(EvalRunner.class);
    public static final List<String> DEFAULT_VERSIONS = List.of("mixed+verifier", "mixed", "all-local+verifier");
    static final BigDecimal DEFAULT_CAP = new BigDecimal("2.00");

    /** {@code POST /evals/runs}; null fields take their defaults (the three versions, TUNING, 1 trial, $2). */
    public record RunRequest(List<String> versions, EvalCase.Split split, List<String> cases, Integer trials,
                             BigDecimal capUsd) { }

    private final EvalCases cases;
    private final EvalRecords records;
    private final Replays replays;
    private final Investigations investigations;
    private final ModelGateway gateway;
    private final EvalReport report;
    private final TransactionTemplate tx;
    private final AgentProperties properties;
    private final ExecutorService oneAtATime = Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
    private final Set<String> queued = new HashSet<>();

    EvalRunner(EvalCases cases, EvalRecords records, Replays replays, Investigations investigations,
               ModelGateway gateway, EvalReport report, TransactionTemplate tx, AgentProperties properties) {
        this.cases = cases;
        this.records = records;
        this.replays = replays;
        this.investigations = investigations;
        this.gateway = gateway;
        this.report = report;
        this.tx = tx;
        this.properties = properties;
    }

    /**
     * Saves the run and queues it.
     *
     * @throws IllegalArgumentException for a malformed request; {@code ModelUnavailableException} for a version
     *                                  whose profile can't run here (e.g. Anthropic without a credential)
     */
    public String start(RunRequest r) {
        List<String> versions = r.versions() == null || r.versions().isEmpty() ? DEFAULT_VERSIONS : r.versions();
        versions.forEach(v -> gateway.requireProfile(InvestigationVersion.parse(v).profile()));
        int trials = r.trials() == null ? 1 : r.trials();
        if (trials < 1 || trials > 10) {
            throw new IllegalArgumentException("trials must be between 1 and 10");
        }
        BigDecimal cap = r.capUsd() == null ? DEFAULT_CAP : r.capUsd();
        if (cap.signum() <= 0) {
            throw new IllegalArgumentException("cap_usd must be positive");
        }
        EvalCase.Split split = r.split() == null && (r.cases() == null || r.cases().isEmpty())
                ? EvalCase.Split.TUNING : r.split();
        String runId = "run-" + UUID.randomUUID().toString().substring(0, 8);
        records.insertRun(new Run(runId, List.copyOf(versions), split, r.cases() == null ? List.of() : r.cases(),
                trials, cap, null, null, null));
        submit(runId);
        return runId;
    }

    /** After a restart: carries on every run that hadn't finished. */
    @EventListener(ApplicationReadyEvent.class)
    void resume() {
        records.unfinishedRuns().forEach(this::submit);
    }

    private synchronized void submit(String runId) {
        if (queued.add(runId)) {
            oneAtATime.submit(() -> {
                try {
                    execute(runId);
                } catch (RuntimeException e) {
                    LOG.error("eval run {} stopped: {}", runId, e.toString(), e);
                } finally {
                    synchronized (this) {
                        queued.remove(runId);
                    }
                }
            });
        }
    }

    void execute(String runId) {
        Run run = records.run(runId).orElseThrow();
        Map<String, String> started = new HashMap<>();
        records.trials(runId).forEach(t -> started.put(key(t.version(), t.caseId(), t.trial()), t.investigationId()));
        String stopped = null;
        plan:
        for (EvalCase c : cases.approved(run.split(), run.caseIds())) {
            ReplayAlert alert = null;
            for (int trial = 1; trial <= run.trials(); trial++) {
                for (String version : run.versions()) {
                    String inv = started.get(key(version, c.caseId(), trial));
                    if (inv != null) {
                        investigations.start(inv); // idempotent: still QUEUED after a crash, or already running
                    } else if (run.capUsd().subtract(records.spent(runId))
                            .compareTo(properties.limits().budgetUsd()) < 0) {
                        stopped = "cap $%s reached: trials from %s (version %s, trial %d) on were not started"
                                .formatted(run.capUsd(), c.caseId(), version, trial);
                        break plan;
                    } else {
                        if (alert == null) {
                            alert = replays.prepare(c);
                        }
                        inv = begin(runId, c, alert, version, trial);
                    }
                    awaitFinished(inv);
                    records.grade(runId, c, version, trial, inv);
                }
            }
        }
        records.finishRun(runId, stopped);
        report.write(runId);
    }

    /** The investigation and its trial row in one transaction, then the workflow. */
    private String begin(String runId, EvalCase c, ReplayAlert alert, String version, int trial) {
        String alertId = "eval-%s-%s-%s-t%d".formatted(runId, c.caseId(), version, trial);
        String inv = tx.execute(status -> {
            String id = replays.create(c, alert, version, alertId);
            records.insertTrial(runId, version, c.caseId(), trial, id);
            return id;
        });
        investigations.start(inv);
        LOG.info("eval run {}: {} trial {} on {} is {}", runId, c.caseId(), trial, version, inv);
        return inv;
    }

    /** The workflow ends itself at its hard limit; past twice that, the trial is graded as it stands. */
    private void awaitFinished(String inv) {
        Instant giveUp = Instant.now().plus(properties.limits().hardTime().multipliedBy(2));
        while (!records.finished(inv) && Instant.now().isBefore(giveUp)) {
            try {
                Thread.sleep(Duration.ofMillis(250));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted awaiting " + inv, e);
            }
        }
    }

    private static String key(String version, String caseId, int trial) {
        return version + "|" + caseId + "#" + trial;
    }
}
