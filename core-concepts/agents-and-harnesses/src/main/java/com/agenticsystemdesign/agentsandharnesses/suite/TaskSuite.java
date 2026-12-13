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
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The task suite (component 11): saved issues, each run k times as ordinary agent runs, graded only by what the
 * harness checked. A verified fix is a run that ended DONE: VERIFIED by the harness's own checks, approved, published.
 * The report (runs, verified fixes, spend, cost per verified fix, the model) goes to {@code agent.evals.output-dir}.
 *
 * <p>Each run is isolated: it starts from the seeded revision on a scratch branch of its own ({@code eval/<key>}),
 * so what an earlier run (or anyone) published is never its base, and what it publishes never reaches the real
 * destination. Its scope is the one policy gives a maintainer on that issue, with the scratch branch as destination.
 *
 * <p>Approval is the suite bot's, in code only: an Update sent through the {@link WorkflowClient}. {@code Identity}
 * never resolves the bot, so no HTTP caller can decide as it, and the bot holds no maintainer role: the run's
 * validator admits it only because the run is marked {@code eval}, and on no other run.
 */
@Component
public class TaskSuite {

    /** One run of one issue. {@code verdict} is null if nothing was verified. */
    public record RunResult(String issueId, int attempt, String runId, RunOutcome.Status status, Verdict.Kind verdict,
                            double spendUsd, int turns) {

        public boolean verifiedFix() {
            return status == RunOutcome.Status.DONE;
        }
    }

    /** @param costPerVerifiedFix total spend / verified fixes, or null if there were none */
    public record Report(String suiteId, Instant finishedAt, String provider, String model, int runs, int verifiedFixes,
                        double spendUsd, Double costPerVerifiedFix, List<RunResult> results, String savedTo) { }

    private static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
    private static final Duration POLL = Duration.ofMillis(500);
    /** Past the run's own limits (active time, verification): the run is stuck, not slow. */
    private static final Duration GIVE_UP_AFTER = Duration.ofMinutes(30);

    private final WorkflowClient client;
    private final Issues issues;
    private final ToolPolicy policy;
    private final LocalCodeHost codeHost;
    private final ObjectProvider<ModelAdapter> model;
    private final AgentProperties properties;

    public TaskSuite(WorkflowClient client, Issues issues, ToolPolicy policy, LocalCodeHost codeHost,
                     ObjectProvider<ModelAdapter> model, AgentProperties properties) {
        this.client = client;
        this.issues = issues;
        this.policy = policy;
        this.codeHost = codeHost;
        this.model = model;
        this.properties = properties;
    }

    /** Runs every issue {@code repeats} times, one run after another, and saves the report. */
    public Report run(List<String> issueIds, int repeats) {
        String suiteId = "suite" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        List<RunResult> results = new ArrayList<>();
        for (String issueId : issueIds) {
            for (int attempt = 1; attempt <= repeats; attempt++) {
                results.add(runOnce(suiteId, issues.get(issueId), attempt));
            }
        }
        int verified = (int) results.stream().filter(RunResult::verifiedFix).count();
        double spend = results.stream().mapToDouble(RunResult::spendUsd).sum();
        ModelAdapter adapter = model.getIfUnique();
        Path file = properties.evals().outputDir().resolve(suiteId + ".json");
        var report = new Report(suiteId, Instant.now(), adapter == null ? null : adapter.provider(),
                adapter == null ? null : adapter.model(), results.size(), verified, spend,
                verified == 0 ? null : spend / verified, List.copyOf(results), file.toString());
        save(report, file);
        return report;
    }

    private RunResult runOnce(String suiteId, Issue issue, int attempt) {
        String key = suiteId + "." + issue.id().toLowerCase(Locale.ROOT).replace("-", "") + "." + attempt;
        String branch = "eval/" + key;
        codeHost.createBranch(branch, LocalCodeHost.FIRST_REVISION);
        var bot = new Requester(properties.people().suiteBot(), Role.TRIAGER);
        ToolScope maintainers = policy.scopeFor(new Requester(bot.name(), Role.MAINTAINER), issue.audience());
        var spec = new TaskSpec(key, issue.id(), bot, issue.audience(), new ToolScope(maintainers.tools(), branch),
                properties.runLimits(), LocalCodeHost.FIRST_REVISION, true, bot.name());
        String runId = RunIds.run(bot.name(), key);
        AgentRunWorkflow run = client.newWorkflowStub(AgentRunWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS).setWorkflowId(runId).build());
        WorkflowClient.start(run::run, spec);

        String approved = null;
        for (RunView view = nextStop(run, approved); view.phase() != RunView.Phase.FINISHED;
             view = nextStop(run, approved)) {
            approved = view.pendingProposal().snapshotHash();
            run.decide(new Decision(approved, bot, true, "suite " + suiteId + ": the harness verified it"));
        }
        RunOutcome outcome = WorkflowStub.fromTyped(run).getResult(RunOutcome.class);
        Verdict verdict = outcome.findings().verdict();
        return new RunResult(issue.id(), attempt, runId, outcome.status(), verdict == null ? null : verdict.kind(),
                outcome.spendUsd(), outcome.turns());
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

    private static void save(Report report, Path file) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, JSON.writeValueAsString(report));
        } catch (IOException e) {
            throw new UncheckedIOException("could not save the suite report to " + file, e);
        }
    }
}
