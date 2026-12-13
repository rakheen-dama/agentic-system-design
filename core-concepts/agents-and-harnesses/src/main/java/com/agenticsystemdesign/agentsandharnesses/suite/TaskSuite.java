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
import io.temporal.client.WorkflowClient;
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
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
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
 * time anyway.
 *
 * <p>Approval is the suite bot's, in code only: an Update sent through the {@link WorkflowClient}. {@code Identity}
 * never resolves the bot, so no HTTP caller can decide as it, and the bot holds no maintainer role: the run's
 * validator admits it only because the run is marked {@code eval}, and on no other run.
 */
@Component
public class TaskSuite {

    /**
     * One run of one issue. {@code verdict} is null if nothing was verified. {@code spendUsd} is what the trace
     * metered for the run (failed tries at their worst case), {@code reservedUsd} what its budget counted (more only
     * if a call never came back); tokens and model time come from its trace, subagents included; {@code wallMs} is
     * submit to outcome.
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
                RunResult result = runOnce(suiteId, issue, attempt);
                // What the run's budget counted, never less than its metered rows: the suite errs high, like the run.
                spent += Math.max(result.reservedUsd(), result.metered().costUsd());
                results.add(result);
            }
        }
        return save(report(suiteId, started, runCap, suiteCap, spent, results, skipped));
    }

    private RunResult runOnce(String suiteId, Issue issue, int attempt) {
        String key = suiteId + "." + issue.id().toLowerCase(Locale.ROOT).replace("-", "") + "." + attempt;
        String branch = "eval/" + key;
        codeHost.createBranch(branch, LocalCodeHost.FIRST_REVISION);
        var bot = new Requester(properties.people().suiteBot(), Role.TRIAGER);
        ToolScope maintainers = policy.scopeFor(new Requester(bot.name(), Role.MAINTAINER), issue.audience());
        var spec = new TaskSpec(key, issue.id(), bot, issue.audience(), new ToolScope(maintainers.tools(), branch),
                properties.runLimits(), LocalCodeHost.FIRST_REVISION, properties.people().maintainers(), true,
                bot.name());
        String runId = RunIds.run(bot.name(), key);
        AgentRunWorkflow run = client.newWorkflowStub(AgentRunWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS).setWorkflowId(runId)
                .setWorkflowExecutionTimeout(RunLimits.executionTimeout(spec.limits())).build());
        long start = System.nanoTime();
        WorkflowClient.start(run::run, spec);

        String approved = null;
        for (RunView view = nextStop(run, approved); view.phase() != RunView.Phase.FINISHED;
             view = nextStop(run, approved)) {
            approved = view.pendingProposal().snapshotHash();
            run.decide(new Decision(approved, bot, true, "suite " + suiteId + ": the harness verified it"));
        }
        RunOutcome outcome = WorkflowStub.fromTyped(run).getResult(RunOutcome.class);
        long wallMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        Verdict verdict = outcome.findings().verdict();
        return new RunResult(issue.id(), attempt, runId, outcome.status(), verdict == null ? null : verdict.kind(),
                outcome.turns(), outcome.spendUsd(), outcome.reservedUsd(), metering.totals(runId), wallMs,
                outcome.summary());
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

    /** Waits until the run has ended, or waits on a proposal the bot hasn't approved yet. */
    private static RunView nextStop(AgentRunWorkflow run, String alreadyApproved) {
        Instant giveUp = Instant.now().plus(GIVE_UP_AFTER);
        while (Instant.now().isBefore(giveUp)) {
            RunView view = run.view();
            boolean waitingOnANewHash = view.phase() == RunView.Phase.AWAITING_APPROVAL
                    && view.pendingProposal() != null
                    && !view.pendingProposal().snapshotHash().equals(alreadyApproved);
            if (view.phase() == RunView.Phase.FINISHED || waitingOnANewHash) {
                return view;
            }
            try {
                Thread.sleep(POLL);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while waiting for a suite run", e);
            }
        }
        WorkflowStub.fromTyped(run).cancel();
        throw new IllegalStateException("a suite run neither finished nor asked for approval in " + GIVE_UP_AFTER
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
                    x.issueId(), x.attempt(), x.status(), x.verdict() == null ? "-" : x.verdict(), x.turns(),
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
