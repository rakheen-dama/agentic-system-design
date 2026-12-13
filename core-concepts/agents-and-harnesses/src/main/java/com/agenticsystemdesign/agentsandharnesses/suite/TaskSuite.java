package com.agenticsystemdesign.agentsandharnesses.suite;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Issue;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelAdapter;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunIds;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskQueues;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.contracts.Verdict;
import com.agenticsystemdesign.agentsandharnesses.fixtures.Issues;
import com.agenticsystemdesign.agentsandharnesses.policy.ToolPolicy;
import com.agenticsystemdesign.agentsandharnesses.publish.LocalCodeHost;
import com.agenticsystemdesign.agentsandharnesses.run.RunLimits;
import com.agenticsystemdesign.agentsandharnesses.trace.Metering;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The task suite (component 11): saved issues, each run k times as ordinary agent runs, graded only by what the
 * harness checked. A verified fix is a run that ended DONE: VERIFIED by the harness's own checks, approved, published.
 * The report (per run: outcome, verdict, turns, tokens, cost, time; totals: verified fixes, cost per verified fix, the
 * model) goes to {@code agent.evals.output-dir} as JSON and as a text table.
 *
 * <p>Each run is isolated: it starts from the seeded revision on a scratch branch of its own ({@code eval/<key>}),
 * so what an earlier run (or anyone) published is never its base, and what it publishes never reaches the real
 * destination. Its scope is the one policy gives a maintainer on that issue, with the scratch branch as destination.
 *
 * <p>Money: every run gets the same per-run cap (so runs are comparable), and the suite starts a run only if its
 * cap still fits in what is left of the suite's cap ({@link AgentProperties#suiteBudgetUsd()}). A run never spends
 * past its own cap (the gateway's guarantee), so the suite never spends past its own; the runs it can't afford are
 * reported as skipped. Runs go one after another: the arithmetic stays exact, and a local model serves one call at a
 * time anyway. One suite at a time per app ({@link SuiteAlreadyRunning} otherwise), so the cap holds across
 * concurrent requests too (one app on the laptop; several instances would need the cap in the database).
 *
 * <p>A run that fails as a workflow (terminated, or stuck past {@link #GIVE_UP_AFTER} and cancelled) is reported
 * with no status, charged its whole cap, and stopped if it is still open; the suite goes on with the next run. If
 * Temporal can't confirm the run is closed, the suite stops ({@link RunNotStopped}) rather than start another run
 * beside it, and no new suite starts until Temporal reports that run closed. An interrupted suite stops at once.
 *
 * <p>Approval is the suite bot's, in code only: an Update sent through the {@link WorkflowClient}. {@code Identity}
 * never resolves the bot, so no HTTP caller can decide as it, and the bot holds no maintainer role: the run's
 * validator admits it only because the run is marked {@code eval}, and on no other run.
 */
@Component
public class TaskSuite {

    /**
     * One run of one issue. {@code status} is null if the run failed as a workflow (no outcome: {@code summary}
     * says why, and {@code spendUsd} and {@code reservedUsd} are its whole cap). {@code verdict} is null if nothing
     * was verified. {@code spendUsd} is what the trace metered for the run (failed tries at their worst case),
     * {@code reservedUsd} what its budget counted (more only if a call never came back); tokens and model time come
     * from its trace, subagents included; {@code wallMs} is submit to outcome.
     */
    public record RunResult(String issueId, int attempt, String runId, RunOutcome.Status status, Verdict.Kind verdict,
                            int turns, double spendUsd, double reservedUsd, Metering.Totals metered, long wallMs,
                            String summary) {

        public boolean verifiedFix() {
            return status == RunOutcome.Status.DONE;
        }
    }

    /**
     * @param spendUsd           the runs' metered spend
     * @param reservedUsd        what the suite's cap counted: each run's reservation, never less than its metered
     *                           spend
     * @param costPerVerifiedFix metered spend / verified fixes, or null if there were none
     * @param verifiedByIssue    verified fixes out of runs, per issue ("2/3")
     * @param skipped            runs not started because the suite's cap could not cover another run's cap
     */
    public record Report(String suiteId, Instant startedAt, Instant finishedAt, String provider, String model,
                         double runBudgetUsd, double suiteBudgetUsd, int runs, int verifiedFixes, double spendUsd,
                         double reservedUsd, Double costPerVerifiedFix, Map<String, String> verifiedByIssue, long inputTokens,
                         long cachedTokens, long outputTokens, List<RunResult> results, List<String> skipped,
                         String savedTo) {
    }

    /** Another suite is running: one at a time, so the suite cap is global. */
    public static final class SuiteAlreadyRunning extends RuntimeException {

        SuiteAlreadyRunning() {
            super("a suite is already running: one at a time, so its cap holds");
        }
    }

    /**
     * A failed run could not be confirmed closed: the suite stops rather than start another run beside it, and a new
     * suite is refused while that run may still be open.
     */
    public static final class RunNotStopped extends RuntimeException {

        private final String runId;

        RunNotStopped(String runId, RuntimeException cause) {
            this(runId, "could not stop suite run " + runId + " (" + cause.getMessage() + "): the suite stopped so "
                    + "that no other run starts beside it", cause);
        }

        private RunNotStopped(String runId, String message, RuntimeException cause) {
            super(message, cause);
            this.runId = runId;
        }

        static RunNotStopped stillOpen(String runId, RuntimeException cause) {
            return new RunNotStopped(runId, "suite run " + runId + " may still be open"
                    + (cause == null ? "" : " (" + cause.getMessage() + ")")
                    + ": no new suite starts until Temporal reports it closed", cause);
        }

        public String runId() {
            return runId;
        }
    }

    private static final Logger log = LoggerFactory.getLogger("harness");
    private static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
    private static final Duration POLL = Duration.ofMillis(500);
    /** Past the run's own limits (active time, verification): the run is stuck, not slow. */
    private static final Duration GIVE_UP_AFTER = Duration.ofMinutes(30);

    private final WorkflowClient client;
    private final Issues issues;
    private final ToolPolicy policy;
    private final LocalCodeHost codeHost;
    private final ObjectProvider<ModelAdapter> model;
    private final Metering metering;
    private final AgentProperties properties;
    private final ReentrantLock oneAtATime = new ReentrantLock();
    /** A run an earlier suite could not confirm stopped, until Temporal reports it closed. Guarded by the lock. */
    private String leftOpen;

    public TaskSuite(WorkflowClient client, Issues issues, ToolPolicy policy, LocalCodeHost codeHost,
                     ObjectProvider<ModelAdapter> model, Metering metering, AgentProperties properties) {
        this.client = client;
        this.issues = issues;
        this.policy = policy;
        this.codeHost = codeHost;
        this.model = model;
        this.metering = metering;
        this.properties = properties;
    }

    /** Runs every issue {@code repeats} times, one run after another, within the suite's cap, and saves the report. */
    public Report run(List<String> issueIds, int repeats) {
        return run(issueIds, repeats, properties.suiteBudgetUsd());
    }

    Report run(List<String> issueIds, int repeats, double suiteCap) {
        if (!oneAtATime.tryLock()) {
            throw new SuiteAlreadyRunning();
        }
        try {
            refuseWhileARunIsLeftOpen();
            return runAlone(issueIds, repeats, suiteCap);
        } catch (RunNotStopped e) {
            leftOpen = e.runId(); // kept past the lock: the next suite checks it first
            throw e;
        } finally {
            oneAtATime.unlock();
        }
    }

    /** Clears {@link #leftOpen} once Temporal reports the run closed (or never started); refuses otherwise. */
    private void refuseWhileARunIsLeftOpen() {
        if (leftOpen == null) {
            return;
        }
        WorkflowExecutionStatus status;
        try {
            status = client.newUntypedWorkflowStub(leftOpen).describe().getStatus();
        } catch (WorkflowNotFoundException closedOrNeverStarted) {
            status = null; // closed and past Temporal's retention, or never started
        } catch (RuntimeException unreachable) {
            throw RunNotStopped.stillOpen(leftOpen, unreachable);
        }
        if (status == WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING) {
            throw RunNotStopped.stillOpen(leftOpen, null);
        }
        leftOpen = null;
    }

    private Report runAlone(List<String> issueIds, int repeats, double suiteCap) {
        List<Issue> saved = issueIds.stream().map(issues::get).toList(); // an unknown id fails before any run
        String suiteId = "suite" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        Instant started = Instant.now();
        double runCap = properties.runBudgetUsd();
        double spent = 0;
        List<RunResult> results = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (Issue issue : saved) {
            for (int attempt = 1; attempt <= repeats; attempt++) {
                if (spent + runCap > suiteCap) {
                    skipped.add(issue.id() + " #" + attempt);
                    continue;
                }
                RunResult result = runOnce(suiteId, issue, attempt, runCap);
                // What the run's budget counted, never less than its metered rows: the suite errs high, like the run.
                spent += Math.max(result.reservedUsd(), result.metered().costUsd());
                results.add(result);
            }
        }
        return save(report(suiteId, started, runCap, suiteCap, spent, results, skipped));
    }

    /** One run; if it fails as a workflow, a result that says so and charges its whole cap, and it is stopped. */
    private RunResult runOnce(String suiteId, Issue issue, int attempt, double runCap) {
        String key = suiteId + "." + issue.id().toLowerCase(Locale.ROOT).replace("-", "") + "." + attempt;
        var bot = new Requester(properties.people().suiteBot(), Role.TRIAGER);
        String runId = RunIds.run(bot.name(), key);
        long start = System.nanoTime();
        try {
            RunOutcome outcome = runToTheEnd(suiteId, issue, key, bot, runId);
            Verdict verdict = outcome.findings().verdict();
            return new RunResult(issue.id(), attempt, runId, outcome.status(),
                    verdict == null ? null : verdict.kind(), outcome.turns(), outcome.spendUsd(),
                    outcome.reservedUsd(), metering.totals(runId),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), outcome.summary());
        } catch (RuntimeException e) {
            stop(client.newUntypedWorkflowStub(runId), runId);
            if (Thread.currentThread().isInterrupted()) {
                throw e; // the suite itself is being stopped
            }
            log.warn("suite {}: run {} failed; going on with the next", suiteId, runId, e);
            return new RunResult(issue.id(), attempt, runId, null, null, 0, runCap, runCap, metering.totals(runId),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), "the run failed: " + e.getMessage());
        }
    }

    /**
     * Terminates the run if it is still open, so it neither spends nor holds the model. Only Temporal's "not found"
     * (already closed, or never started) counts as closed; any other failure is {@link RunNotStopped}.
     */
    static void stop(WorkflowStub run, String runId) {
        try {
            run.terminate("the suite gave up on this run");
        } catch (WorkflowNotFoundException alreadyClosedOrNeverStarted) {
            // nothing to stop
        } catch (RuntimeException e) {
            throw new RunNotStopped(runId, e);
        }
    }

    private RunOutcome runToTheEnd(String suiteId, Issue issue, String key, Requester bot, String runId) {
        String branch = "eval/" + key;
        codeHost.createBranch(branch, LocalCodeHost.FIRST_REVISION);
        ToolScope maintainers = policy.scopeFor(new Requester(bot.name(), Role.MAINTAINER), issue.audience());
        var spec = new TaskSpec(key, issue.id(), bot, issue.audience(), new ToolScope(maintainers.tools(), branch),
                properties.runLimits(), LocalCodeHost.FIRST_REVISION, properties.people().maintainers(), true,
                bot.name());
        AgentRunWorkflow run = client.newWorkflowStub(AgentRunWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS).setWorkflowId(runId)
                .setWorkflowExecutionTimeout(RunLimits.executionTimeout(spec.limits())).build());
        WorkflowClient.start(run::run, spec);

        String approved = null;
        for (Optional<String> next = nextProposal(run, null); next.isPresent(); next = nextProposal(run, approved)) {
            approved = next.get();
            run.decide(new Decision(approved, bot, true, "suite " + suiteId + ": the harness verified it"));
        }
        return WorkflowStub.fromTyped(run).getResult(RunOutcome.class); // throws if it failed as a workflow
    }

    private Report report(String suiteId, Instant started, double runCap, double suiteCap, double spent,
                          List<RunResult> results, List<String> skipped) {
        int verified = (int) results.stream().filter(RunResult::verifiedFix).count();
        double metered = results.stream().mapToDouble(RunResult::spendUsd).sum();
        Map<String, String> byIssue = new LinkedHashMap<>();
        results.stream().collect(Collectors.groupingBy(RunResult::issueId, LinkedHashMap::new, Collectors.toList()))
                .forEach((issue, runs) -> byIssue.put(issue,
                        runs.stream().filter(RunResult::verifiedFix).count() + "/" + runs.size()));
        ModelAdapter adapter = model.getIfUnique();
        Path file = properties.evals().outputDir().resolve(suiteId + ".json");
        return new Report(suiteId, started, Instant.now(), adapter == null ? null : adapter.provider(),
                adapter == null ? null : adapter.model(), runCap, suiteCap, results.size(), verified, metered, spent,
                verified == 0 ? null : metered / verified, byIssue,
                results.stream().mapToLong(r -> r.metered().inputTokens()).sum(),
                results.stream().mapToLong(r -> r.metered().cachedTokens()).sum(),
                results.stream().mapToLong(r -> r.metered().outputTokens()).sum(),
                List.copyOf(results), List.copyOf(skipped), file.toString());
    }

    /**
     * The hash of a proposal the bot hasn't approved yet, once the run waits on one; empty once Temporal reports the
     * run closed (ended, terminated, failed): then its result is there and says how. A FINISHED run is still saving
     * its outcome, so it is polled until it closes, within the same deadline.
     */
    private static Optional<String> nextProposal(AgentRunWorkflow run, String alreadyApproved) {
        WorkflowStub stub = WorkflowStub.fromTyped(run);
        Instant giveUp = Instant.now().plus(GIVE_UP_AFTER);
        while (Instant.now().isBefore(giveUp)) {
            if (stub.describe().getStatus() != WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING) {
                return Optional.empty();
            }
            RunView view = run.view();
            if (view.phase() == RunView.Phase.AWAITING_APPROVAL && view.pendingProposal() != null
                    && !view.pendingProposal().snapshotHash().equals(alreadyApproved)) {
                return Optional.of(view.pendingProposal().snapshotHash());
            }
            try {
                Thread.sleep(POLL);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while waiting for a suite run", e);
            }
        }
        stub.cancel();
        throw new IllegalStateException("a suite run neither closed nor asked for approval in " + GIVE_UP_AFTER
                + "; cancelled it");
    }

    /** The JSON report, and a text table beside it for people. */
    private static Report save(Report report) {
        Path json = Path.of(report.savedTo());
        try {
            Files.createDirectories(json.getParent());
            Files.writeString(json, JSON.writeValueAsString(report));
            Files.writeString(json.resolveSibling(report.suiteId() + ".txt"), table(report));
        } catch (IOException e) {
            throw new UncheckedIOException("could not save the suite report to " + json, e);
        }
        return report;
    }

    static String table(Report r) {
        var out = new StringBuilder();
        out.append(String.format(Locale.ROOT, "%s  %s/%s  %s .. %s%n", r.suiteId(), r.provider(), r.model(),
                r.startedAt(), r.finishedAt()));
        out.append(String.format(Locale.ROOT, "caps: $%.2f per run, $%.2f per suite%n%n", r.runBudgetUsd(),
                r.suiteBudgetUsd()));
        out.append(String.format(Locale.ROOT, "%-10s %2s  %-10s %-10s %5s %6s %8s %8s %7s %10s %10s %8s %8s%n",
                "issue", "#", "status", "verdict", "turns", "calls", "in", "cached", "out", "cost $", "reserved $",
                "model s", "wall s"));
        for (RunResult x : r.results()) {
            Metering.Totals m = x.metered();
            out.append(String.format(Locale.ROOT, "%-10s %2d  %-10s %-10s %5d %6d %8d %8d %7d %10.6f %10s %8.1f %8.1f%n",
                    x.issueId(), x.attempt(), x.status() == null ? "FAILED" : x.status(),
                    x.verdict() == null ? "-" : x.verdict(), x.turns(),
                    m.modelCalls(), m.inputTokens(), m.cachedTokens(), m.outputTokens(), x.spendUsd(),
                    reserved(x), m.modelLatencyMs() / 1000.0, x.wallMs() / 1000.0));
        }
        out.append(String.format(Locale.ROOT, "%nverified fixes: %d/%d %s; spend $%.6f (reserved $%.6f); "
                        + "cost per verified fix: %s%n", r.verifiedFixes(), r.runs(), r.verifiedByIssue(), r.spendUsd(),
                r.reservedUsd(),
                r.costPerVerifiedFix() == null ? "-" : String.format(Locale.ROOT, "$%.6f", r.costPerVerifiedFix())));
        out.append(String.format(Locale.ROOT, "tokens: in %d (cached %d), out %d%n", r.inputTokens(),
                r.cachedTokens(), r.outputTokens()));
        if (!r.skipped().isEmpty()) {
            out.append("skipped (suite cap): ").append(r.skipped()).append(System.lineSeparator());
        }
        return out.toString();
    }

    /** What the budget counted, where it differs from the metered spend ("-" where they agree). */
    private static String reserved(RunResult r) {
        return Math.abs(r.reservedUsd() - r.spendUsd()) < 1e-6 ? "-"
                : String.format(Locale.ROOT, "%.6f", r.reservedUsd());
    }
}
