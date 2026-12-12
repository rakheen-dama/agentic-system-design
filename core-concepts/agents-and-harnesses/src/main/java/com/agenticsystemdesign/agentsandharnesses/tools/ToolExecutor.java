package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.Faults;
import com.agenticsystemdesign.agentsandharnesses.context.ArtifactStore;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway;
import com.agenticsystemdesign.agentsandharnesses.gateway.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.task.LeaseLostException;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import com.agenticsystemdesign.agentsandharnesses.trace.Trace;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs the tool calls of one model turn. For each call:
 * <ol>
 *   <li>Deny by default: a tool not in this task's scope is never run.</li>
 *   <li>Arguments that didn't parse or don't match the schema go back to the model as an error it can fix.</li>
 *   <li>A transient failure of a READ tool (the code host's 503) is retried with backoff; the wait counts against
 *       the run's deadline like any other time.</li>
 *   <li>A refusal (path outside the workspace, destination not allowed) goes back as DENIED with the reason.</li>
 *   <li>A result too big for the prompt is stored as an artifact; the model gets an excerpt and a reference.</li>
 * </ol>
 * When every call in the turn is a READ tool, they run at the same time (at most {@code max-parallel}): the user
 * waits for the slowest read, not the sum. Anything that writes runs alone, in the order the model asked.
 */
@Component
public class ToolExecutor {

    private final Trace trace;
    private final ArtifactStore artifacts;
    private final TaskStore tasks;
    private final TransactionTemplate tx;
    private final Faults faults;
    private final java.time.Duration writeLease;
    private final AgentProperties.Tools config;
    private final int maxResultChars;
    private final Semaphore permits;

    public ToolExecutor(Trace trace, ArtifactStore artifacts, TaskStore tasks, TransactionTemplate tx, Faults faults,
                        AgentProperties props) {
        this.trace = trace;
        this.artifacts = artifacts;
        this.tasks = tasks;
        this.tx = tx;
        this.faults = faults;
        // Long enough for the slowest write tool (a sandboxed test run) plus a normal lease.
        this.writeLease = props.sandbox().timeout().plus(props.workers().lease());
        this.config = props.tools();
        this.maxResultChars = props.context().toolResultMaxChars();
        this.permits = new Semaphore(props.tools().maxParallel());
    }

    public record Executed(ToolCall call, ToolResult result) { }

    public List<Executed> execute(List<ToolCall> calls, Map<String, Tool> available, ToolContext ctx) {
        return execute(calls, available, ctx, true);
    }

    /**
     * @param parallelAllowed false for calls made from inside a tool (the subagent's): a nested batch waiting for
     *                        permits its parent holds would deadlock (found by code review)
     */
    public List<Executed> execute(List<ToolCall> calls, Map<String, Tool> available, ToolContext ctx,
                                  boolean parallelAllowed) {
        boolean allReads = parallelAllowed && calls.size() > 1 && calls.stream()
                .allMatch(c -> available.containsKey(c.name()) && available.get(c.name()).kind() == Tool.Kind.READ);
        return allReads ? parallel(calls, available, ctx) : sequential(calls, available, ctx);
    }

    private List<Executed> sequential(List<ToolCall> calls, Map<String, Tool> available, ToolContext ctx) {
        List<Executed> out = new ArrayList<>();
        ToolResult stopper = null;
        for (ToolCall call : calls) {
            if (stopper != null) {
                // finish_task or publish_fix ended the turn: later calls are answered, not run, so the transcript
                // stays valid (every call has a result).
                out.add(new Executed(call, ToolResult.error("Not run: the run " + (stopper.signal()
                        == ToolResult.Signal.FINISH ? "finished" : "paused for approval") + " before this call.")));
                continue;
            }
            Executed e = one(call, available, ctx);
            out.add(e);
            if (e.result().signal() != ToolResult.Signal.CONTINUE) {
                stopper = e.result();
            }
        }
        return out;
    }

    private List<Executed> parallel(List<ToolCall> calls, Map<String, Tool> available, ToolContext ctx) {
        trace.event(ctx.scope(), "parallel-batch", calls.size() + " read calls: "
                + String.join(", ", calls.stream().map(ToolCall::name).toList()));
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Executed>> futures = calls.stream().map(c -> pool.submit(() -> {
                permits.acquire();
                try {
                    return one(c, available, ctx);
                } finally {
                    permits.release();
                }
            })).toList();
            List<Executed> out = new ArrayList<>();
            for (int i = 0; i < futures.size(); i++) {
                try {
                    out.add(futures.get(i).get());
                } catch (Exception e) {
                    out.add(new Executed(calls.get(i), ToolResult.error("tool failed: " + e.getMessage())));
                }
            }
            return out;
        }
    }

    Executed one(ToolCall call, Map<String, Tool> available, ToolContext ctx) {
        Instant start = Instant.now();
        long t0 = System.nanoTime();
        Tool tool = available.get(call.name());
        ToolResult result;
        if (tool == null) {
            result = ToolResult.denied("There is no tool called '" + call.name() + "' for this task. Available: "
                    + String.join(", ", available.keySet()));
        } else if (call.arguments() == null) {
            result = ToolResult.error("The arguments were not valid JSON: " + call.rawArguments()
                    + ". Send a JSON object that matches the tool's schema.");
        } else {
            List<String> problems = SchemaValidator.validate(tool.definition().parameters(), call.arguments());
            if (!problems.isEmpty()) {
                result = ToolResult.error(call.name() + " was not run: " + String.join("; ", problems)
                        + ". Fix the arguments and call it again.");
            } else if (tool.kind() == Tool.Kind.READ) {
                result = runWithRetries(tool, call, ctx);
            } else {
                // A tool that writes runs holding the task row's lock, with the lease kept current: no other worker
                // can take the task over between "this worker still owns it" and the write (found by review).
                result = tx.execute(status -> {
                    tasks.lockForWrite(ctx.task().id(), ctx.scope().attempt(), writeLease);
                    faults.pauseInsideWrite();
                    return runWithRetries(tool, call, ctx);
                });
            }
        }
        if (result.outcome() == ToolResult.Outcome.OK && result.content().length() > maxResultChars) {
            String ref = artifacts.store(ctx.task().id(), call.name(), result.content());
            result = result.withContent(ArtifactStore.excerpt(ref, result.content(), maxResultChars));
        }
        trace.tool(ctx.scope(), call.name(), start, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0),
                result.outcome().name(), call.rawArguments() + " -> " + firstLine(result.content()));
        return new Executed(call, result);
    }

    private ToolResult runWithRetries(Tool tool, ToolCall call, ToolContext ctx) {
        int attempts = tool.kind() == Tool.Kind.READ ? config.retryAttempts() : 1;
        for (int attempt = 1; ; attempt++) {
            Instant start = Instant.now();
            try {
                return tool.handler().run(call.arguments(), ctx);
            } catch (TransientToolException e) {
                if (attempt >= attempts) {
                    return ToolResult.error(call.name() + " failed " + attempt + " times: " + e.getMessage()
                            + ". The service may be down; try later or continue without it.");
                }
                var wait = ModelGateway.backoff(config.retryBaseDelay(), config.retryBaseDelay().multipliedBy(8),
                        attempt, null);
                if (wait.toMillis() >= ctx.millisLeft()) {
                    return ToolResult.error(call.name() + " failed " + attempt + " times: " + e.getMessage()
                            + ". The run's deadline leaves no time to retry.");
                }
                trace.tool(ctx.scope(), call.name(), start, 0, "RETRY",
                        "attempt " + attempt + ": " + e.getMessage() + "; retrying in " + wait.toMillis() + "ms");
                sleep(wait.toMillis());
            } catch (LeaseLostException e) {
                throw e;
            } catch (PermissionDeniedException e) {
                return ToolResult.denied(e.getMessage());
            } catch (ToolException | NoSuchElementException e) {
                return ToolResult.error(e.getMessage());
            } catch (RuntimeException e) {
                return ToolResult.error(call.name() + " failed: " + e.getMessage());
            }
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String firstLine(String s) {
        int nl = s.indexOf('\n');
        return nl < 0 ? s : s.substring(0, nl);
    }
}
