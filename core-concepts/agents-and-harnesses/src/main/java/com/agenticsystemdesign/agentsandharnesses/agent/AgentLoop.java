package com.agenticsystemdesign.agentsandharnesses.agent;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.Faults;
import com.agenticsystemdesign.agentsandharnesses.agent.RunLimits.Verdict;
import com.agenticsystemdesign.agentsandharnesses.approval.ApprovalGate;
import com.agenticsystemdesign.agentsandharnesses.context.ContextBuilder;
import com.agenticsystemdesign.agentsandharnesses.gateway.BudgetExceededException;
import com.agenticsystemdesign.agentsandharnesses.gateway.ContextOverflowException;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelResponse;
import com.agenticsystemdesign.agentsandharnesses.gateway.RunScope;
import com.agenticsystemdesign.agentsandharnesses.gateway.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.task.Findings;
import com.agenticsystemdesign.agentsandharnesses.task.Issue;
import com.agenticsystemdesign.agentsandharnesses.task.Issues;
import com.agenticsystemdesign.agentsandharnesses.task.LeaseLostException;
import com.agenticsystemdesign.agentsandharnesses.task.RunLog;
import com.agenticsystemdesign.agentsandharnesses.task.Task;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStatus;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import com.agenticsystemdesign.agentsandharnesses.task.Workspaces;
import com.agenticsystemdesign.agentsandharnesses.tools.Tool;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolContext;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolExecutor.Executed;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolExecutor;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolResult;
import com.agenticsystemdesign.agentsandharnesses.tools.Tools;
import com.agenticsystemdesign.agentsandharnesses.trace.Trace;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The agent loop. The model is stateless: each turn the harness sends the conversation so far, the model either
 * asks for tools or answers, and the harness runs the tools and appends the results, linked to the calls by id.
 * The loop ends when the model says it is done (finish_task, or an answer with no tool calls), when a limit stops
 * it, or when it pauses for a person. Every completed exchange is saved before the next turn, so another worker can
 * carry on from exactly here.
 */
@Component
public class AgentLoop {

    private static final Logger log = LoggerFactory.getLogger("harness");

    public enum Outcome { FINISHED, STOPPED, PAUSED, FAILED, LOST }

    private final TaskStore tasks;
    private final RunLog runLog;
    private final Issues issues;
    private final Workspaces workspaces;
    private final Tools tools;
    private final ToolExecutor executor;
    private final ContextBuilder context;
    private final ModelGateway gateway;
    private final RunLimits limits;
    private final Verifier verifier;
    private final ApprovalGate approvals;
    private final Findings findings;
    private final Trace trace;
    private final Faults faults;
    private final AgentProperties props;

    public AgentLoop(TaskStore tasks, RunLog runLog, Issues issues, Workspaces workspaces, Tools tools,
                     ToolExecutor executor, ContextBuilder context, ModelGateway gateway, RunLimits limits,
                     Verifier verifier, ApprovalGate approvals, Findings findings, Trace trace, Faults faults,
                     AgentProperties props) {
        this.tasks = tasks;
        this.runLog = runLog;
        this.issues = issues;
        this.workspaces = workspaces;
        this.tools = tools;
        this.executor = executor;
        this.context = context;
        this.gateway = gateway;
        this.limits = limits;
        this.verifier = verifier;
        this.approvals = approvals;
        this.findings = findings;
        this.trace = trace;
        this.faults = faults;
        this.props = props;
    }

    /** Runs a task this worker has just claimed, until it finishes, stops, pauses or the lease is lost. */
    public Outcome run(Task task, String worker) {
        RunScope scope = new RunScope(task.id(), task.attempt(), worker, "main");
        Issue issue = issues.get(task.issueId());
        Map<String, Tool> available = tools.inScope(task.tools());
        List<ToolDefinition> definitions = Tools.definitions(available);
        ToolContext ctx = new ToolContext(task, scope, workspaces.dirs(task.id()), issue, null);
        Clock clock = new Clock();
        try {
            int saved = runLog.load(task.id()).size();
            trace.event(scope, "claimed", "attempt " + task.attempt() + " on " + worker
                    + (saved == 0 ? ", new run" : ", resuming from " + saved + " saved messages"));
            if (saved == 0) {
                runLog.append(scope, List.of(
                        Message.system(Prompts.system(task.tools(), props.publish().allowedDestinations())),
                        Message.user(Prompts.task(issue))));
            }
            // Back from a pause? Act on the person's decision first (publish, re-ask or record the rejection).
            if (approvals.onResume(ctx).orElse(false)) {
                return pause(scope, clock);
            }
            int failuresInARow = 0;
            while (true) {
                Task now = tasks.get(task.id());
                long active = now.activeMs() + clock.sinceCheckpoint();
                Verdict before = limits.beforeTurn(now, active);
                if (before instanceof Verdict.Stop stop) {
                    return stop(ctx, stop.reason(), clock);
                }
                if (before instanceof Verdict.WrapUp wrapUp) {
                    runLog.append(scope, List.of(Message.user(Prompts.wrapUp(wrapUp.why()))));
                    tasks.markWrapUpSent(task.id(), task.attempt());
                    trace.event(scope, "wrap-up", wrapUp.why());
                }

                // The hard deadline, as a point in time: the model call and every tool (the subagent too) stop by then.
                // Measured again here: the wrap-up writes above took time too (found by review).
                long remaining = limits.remainingMs(now, now.activeMs() + clock.sinceCheckpoint());
                if (remaining <= 0) {
                    return stop(ctx, "hard deadline reached (" + now.hardDeadlineMs() / 1000 + " s of active time)",
                            clock);
                }
                java.time.Instant hardStop = java.time.Instant.now().plusMillis(remaining);

                // 1. What the model sees: built from the saved log (prefix stable, maybe compacted).
                var view = context.build(now, runLog.load(task.id()), definitions, scope);
                // 2. One model call, cut off at the hard deadline.
                ModelResponse response;
                try {
                    response = TimedCall.within(gateway, new ModelRequest(scope, "turn", view.messages(),
                            definitions, props.limits().replyTokens(), false), millisUntil(hardStop));
                } catch (BudgetExceededException | ContextOverflowException e) {
                    return stop(ctx, e.getMessage(), clock);
                } catch (TimeoutException e) {
                    return stop(ctx, "hard deadline reached during a model call", clock);
                }
                tasks.recordTurn(task.id(), task.attempt(), clock.checkpoint());

                // 3. No tool calls: that is the model's final answer.
                if (response.toolCalls().isEmpty()) {
                    runLog.append(scope, List.of(response.toMessage()));
                    return finish(ctx, "done", response.content(), "", clock);
                }

                // 4. Run the tools, then save the whole exchange (calls + results) as one unit.
                List<Executed> executed = executor.execute(response.toolCalls(), available,
                        ctx.withDeadline(hardStop));
                List<Message> exchange = new ArrayList<>(List.of(response.toMessage()));
                executed.forEach(e -> exchange.add(Message.toolResult(e.call(), e.result().content())));
                runLog.append(scope, exchange);
                tasks.addActiveTime(task.id(), task.attempt(), clock.checkpoint());
                if (faults.shouldCrash(worker, now.turns() + 1)) {
                    throw new SimulatedCrash(worker, task.id(), now.turns() + 1);
                }

                // 5. Did a tool end or pause the run?
                for (Executed e : executed) {
                    if (e.result().signal() == ToolResult.Signal.FINISH) {
                        var args = e.call().arguments();
                        return finish(ctx, args.path("status").asString("done"), args.path("answer").asString(""),
                                args.path("evidence").asString(""), clock);
                    }
                    if (e.result().signal() == ToolResult.Signal.PAUSE) {
                        return pause(scope, clock);
                    }
                }

                // 6. Limits that look at what just happened: failed calls in a row, the same call over and over.
                failuresInARow = executed.stream().allMatch(e -> e.result().failed())
                        ? failuresInARow + executed.size() : 0;
                if (failuresInARow >= limits.repairLimit()) {
                    return stop(ctx, "repair limit: " + failuresInARow + " failed tool calls in a row", clock);
                }
                Verdict after = limits.afterTools(runLog.messages(task.id()), response.toolCalls());
                if (after instanceof Verdict.Stop stop) {
                    return stop(ctx, stop.reason(), clock);
                }
                if (after instanceof Verdict.Nudge nudge) {
                    runLog.append(scope, List.of(Message.user(nudge.message())));
                    trace.event(scope, "repeat-nudge", nudge.message());
                }
            }
        } catch (LeaseLostException e) {
            log.warn("{}: {}", worker, e.getMessage());
            return Outcome.LOST;
        } catch (RuntimeException e) {
            log.error("task {} failed on {}", task.id(), worker, e);
            try {
                trace.event(scope, "failed", e.getMessage());
                tasks.finish(task.id(), task.attempt(), TaskStatus.FAILED, e.getMessage(), null, null);
            } catch (LeaseLostException ignored) {
                return Outcome.LOST;
            }
            return Outcome.FAILED;
        }
    }

    /** What is left until t; zero or less means none, and TimedCall then refuses to start (found by review). */
    private static long millisUntil(java.time.Instant t) {
        return t.toEpochMilli() - System.currentTimeMillis();
    }

    /** The context with the run's hard deadline as it stands now: verification may not run past it either. */
    private ToolContext withRunDeadline(ToolContext ctx, Clock clock) {
        Task now = tasks.get(ctx.task().id());
        long left = limits.remainingMs(now, now.activeMs() + clock.sinceCheckpoint());
        return ctx.withDeadline(java.time.Instant.now().plusMillis(left));
    }

    private Outcome pause(RunScope scope, Clock clock) {
        tasks.addActiveTime(scope.taskId(), scope.attempt(), clock.checkpoint());
        tasks.pauseForApproval(scope.taskId(), scope.attempt());
        trace.event(scope, "paused", "waiting for approval; the worker is released");
        return Outcome.PAUSED;
    }

    /** The model says it is done (or blocked). The harness checks a "done" claim itself before reporting it. */
    private Outcome finish(ToolContext ctx, String status, String answer, String evidence, Clock clock) {
        boolean claimsDone = "done".equals(status);
        Verifier.Verification v = claimsDone ? verifyPublishedOrWorkspace(ctx, clock) : null;
        if (v != null) {
            trace.event(ctx.scope(), "verified", v.status() + ": " + v.detail());
        }
        String report = "Agent's answer (status " + status + "): " + answer
                + (evidence.isBlank() ? "" : "\nAgent's evidence: " + evidence)
                + (v == null ? "" : "\nHarness verification: " + v.status() + " (" + v.detail() + ")")
                + "\nPublished: " + publishedOrNothing(ctx)
                + findingsSection(ctx);
        tasks.addActiveTime(ctx.task().id(), ctx.task().attempt(), clock.checkpoint());
        // DONE means the harness saw the fix work, not that the model said so.
        boolean verified = v != null && v.status().equals("VERIFIED");
        tasks.finish(ctx.task().id(), ctx.task().attempt(), verified ? TaskStatus.DONE : TaskStatus.INCOMPLETE,
                "model: " + status, report, v == null ? null : v.status());
        return Outcome.FINISHED;
    }

    /**
     * The harness ends the run. The report is whatever the agent saved, marked incomplete. If an approved change was
     * already published, the harness still checks it: a published change always comes with its verification.
     */
    private Outcome stop(ToolContext ctx, String reason, Clock clock) {
        trace.event(ctx.scope(), "stopped", reason);
        Verifier.Verification v = approvals.published(ctx.task().id()).isEmpty() ? null
                : verifyPublishedOrWorkspace(ctx, clock);
        if (v != null) {
            trace.event(ctx.scope(), "verified", v.status() + ": " + v.detail());
        }
        List<Message> messages = runLog.messages(ctx.task().id());
        String lastWords = messages.reversed().stream().filter(m -> m.role() == Message.Role.ASSISTANT
                && !m.content().isBlank()).map(Message::content).findFirst().orElse("(nothing)");
        String report = "Stopped by the harness: " + reason + ". The task is incomplete."
                + findingsSection(ctx) + "\nLast thing the agent said: " + lastWords
                + "\nPublished: " + publishedOrNothing(ctx)
                + (v == null ? "" : "\nHarness verification of what was published: " + v.status() + " (" + v.detail() + ")");
        tasks.addActiveTime(ctx.task().id(), ctx.task().attempt(), clock.checkpoint());
        tasks.finish(ctx.task().id(), ctx.task().attempt(), TaskStatus.INCOMPLETE, reason, report,
                v == null ? null : v.status());
        return Outcome.STOPPED;
    }

    /**
     * After a publish, the workspace is checked only if it is still exactly what was published. The check runs within
     * the run's hard deadline (found by review): with no time left, the answer is UNVERIFIED.
     */
    private Verifier.Verification verifyPublishedOrWorkspace(ToolContext ctx, Clock clock) {
        return approvals.driftSincePublished(ctx.task().id())
                .map(drift -> new Verifier.Verification("UNVERIFIED", drift))
                .orElseGet(() -> verifier.verify(withRunDeadline(ctx, clock)));
    }

    private String findingsSection(ToolContext ctx) {
        List<String> saved = findings.of(ctx.task().id());
        return saved.isEmpty() ? "\nFindings saved: none"
                : "\nFindings saved:\n- " + String.join("\n- ", saved);
    }

    private String publishedOrNothing(ToolContext ctx) {
        List<String> published = approvals.published(ctx.task().id());
        return published.isEmpty() ? "nothing" : String.join(", ", published);
    }

    /** Active time: measured between checkpoints and added to the task, so it survives a change of worker. */
    private static final class Clock {

        private long last = System.nanoTime();

        long sinceCheckpoint() {
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - last);
        }

        long checkpoint() {
            long ms = sinceCheckpoint();
            last = System.nanoTime();
            return ms;
        }
    }
}
