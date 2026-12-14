package com.agenticsystemdesign.incidentinvestigationagent.evals;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalRecords.Run;
import com.agenticsystemdesign.incidentinvestigationagent.evals.Replays.ReplayAlert;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelGateway;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationVersion;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationWorkflow;
import io.temporal.api.enums.v1.WorkflowIdConflictPolicy;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowOptions;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Starts eval runs and does their steps. A run is a Temporal workflow ({@link EvalWorkflowImpl}: the order of the
 * trials, the cap, awaiting each investigation); this class saves the run, starts the workflow, and is the workflow's
 * activities (the realm, the trial rows, the grade, the report files).
 *
 * <p>The run's cap is kept by structure: a trial starts only while the cap minus what the run has spent (and
 * reserved) still holds a whole investigation's budget, and each investigation's budget row refuses calls past its
 * own cap. Trials left unstarted are named in the report.
 */
@Component
public class EvalRunner implements EvalActivities {

    private static final Logger LOG = LoggerFactory.getLogger(EvalRunner.class);
    public static final List<String> DEFAULT_VERSIONS = List.of("mixed+verifier", "mixed", "all-local+verifier");
    static final BigDecimal DEFAULT_CAP = new BigDecimal("2.00");

    /** {@code POST /evals/runs}; null fields take their defaults (the three versions, TUNING, 1 trial, $2). */
    public record RunRequest(List<String> versions, EvalCase.Split split, List<String> cases, Integer trials,
                             BigDecimal capUsd) { }

    private final EvalCases cases;
    private final EvalRecords records;
    private final Replays replays;
    private final ModelGateway gateway;
    private final EvalReport report;
    private final TransactionTemplate tx;
    private final AgentProperties properties;
    private final WorkflowClient client;

    EvalRunner(EvalCases cases, EvalRecords records, Replays replays, ModelGateway gateway, EvalReport report,
               TransactionTemplate tx, AgentProperties properties, WorkflowClient client) {
        this.cases = cases;
        this.records = records;
        this.replays = replays;
        this.gateway = gateway;
        this.report = report;
        this.tx = tx;
        this.properties = properties;
        this.client = client;
    }

    /**
     * Saves the run and starts its workflow.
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
        startWorkflow(runId);
        return runId;
    }

    /** After a restart: a run saved but whose workflow never started gets it now (a running one is used as is). */
    @EventListener(ApplicationReadyEvent.class)
    void resume() {
        for (String runId : records.unfinishedRuns()) {
            try {
                startWorkflow(runId);
            } catch (RuntimeException e) {
                LOG.warn("eval run {}: workflow not started (tried again on the next start): {}", runId, e.toString());
            }
        }
    }

    private void startWorkflow(String runId) {
        EvalWorkflow workflow = client.newWorkflowStub(EvalWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(EvalWorkflow.id(runId))
                .setTaskQueue(InvestigationWorkflow.TASK_QUEUE)
                .setWorkflowIdConflictPolicy(WorkflowIdConflictPolicy.WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING)
                .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                .build());
        try {
            WorkflowClient.start(workflow::run, runId);
        } catch (WorkflowExecutionAlreadyStarted closed) {
            // it ran and closed: nothing to start
        }
    }

    // ── The workflow's activities ────────────────────────────────────────────

    @Override
    public Plan plan(String runId) {
        Run run = records.run(runId).orElseThrow();
        List<String> caseIds = cases.approved(run.split(), run.caseIds()).stream().map(EvalCase::caseId).toList();
        return new Plan(caseIds, run.versions(), run.trials(), run.capUsd());
    }

    @Override
    public boolean earlierRunUnfinished(String runId) {
        return records.earlierRunUnfinished(runId);
    }

    @Override
    public boolean capHolds(String runId) {
        Run run = records.run(runId).orElseThrow();
        return run.capUsd().subtract(records.spent(runId)).compareTo(properties.limits().budgetUsd()) >= 0;
    }

    @Override
    public ReplayAlert prepare(String caseId) {
        return replays.prepare(cases.find(caseId).orElseThrow());
    }

    @Override
    public String begin(String runId, String caseId, ReplayAlert alert, String version, int trial) {
        EvalCase c = cases.find(caseId).orElseThrow();
        String alertId = "eval-%s-%s-%s-t%d".formatted(runId, caseId, version, trial);
        String inv = tx.execute(status -> records.trialInvestigation(runId, version, caseId, trial).orElseGet(() -> {
            String id = replays.create(c, alert, version, alertId);
            records.insertTrial(runId, version, caseId, trial, id);
            return id;
        }));
        LOG.info("eval run {}: {} trial {} on {} is {}", runId, caseId, trial, version, inv);
        return inv;
    }

    @Override
    public void grade(String runId, String caseId, String version, int trial, String investigationId) {
        records.grade(runId, cases.find(caseId).orElseThrow(), version, trial, investigationId);
    }

    @Override
    public void finish(String runId, String stopped) {
        tx.executeWithoutResult(status -> {
            records.finishRun(runId, stopped);
            report.write(runId); // reads the run in this transaction: the files exist before anyone sees FINISHED
        });
    }
}
