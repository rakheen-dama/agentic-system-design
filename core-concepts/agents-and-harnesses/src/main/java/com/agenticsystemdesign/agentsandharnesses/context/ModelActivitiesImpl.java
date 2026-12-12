package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.context.RunRecord.Entry;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurn;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurnRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway;
import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;
import io.temporal.failure.ApplicationFailure;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;

/**
 * One model turn as a Temporal activity, on the rate-limited {@code model-calls} queue.
 *
 * <p>Guarantees:
 * <ul>
 *   <li><b>One reply per seq.</b> A retry that finds the reply recorded returns it without calling the model (its
 *       cost and usage come back from the trace). If two attempts race, the first recorded reply wins and both
 *       return it.</li>
 *   <li><b>A cancelled run stops paying.</b> The call runs on its own thread while this one heartbeats; when
 *       Temporal cancels the activity (the hard deadline) or the worker dies, the call's thread is interrupted.</li>
 *   <li><b>No retry that can't help.</b> An exhausted budget and a bad request fail the activity for good.</li>
 * </ul>
 */
@Component
public class ModelActivitiesImpl implements ModelActivities {

    /** The SDK throttles heartbeats to 0.8 x the heartbeat timeout; checking every second keeps cancellation prompt. */
    private static final long HEARTBEAT_EVERY_MILLIS = 1_000;
    static final String BAD_REQUEST = "ModelBadRequest";
    static final String RECORD_CONFLICT = "RunRecordConflict";

    private final RunRecord record;
    private final ContextBuilder contexts;
    private final ModelGateway gateway;
    private final Trace trace;
    private final int replyTokens;

    public ModelActivitiesImpl(RunRecord record, ContextBuilder contexts, ModelGateway gateway, Trace trace,
                               AgentProperties properties) {
        this.record = record;
        this.contexts = contexts;
        this.gateway = gateway;
        this.trace = trace;
        this.replyTokens = properties.limits().replyTokens();
    }

    @Override
    public ModelTurn nextTurn(ModelTurnRequest request) {
        ActivityExecutionContext activity = Activity.getExecutionContext();
        int attempt = activity.getInfo().getAttempt();
        String runId = request.runId();
        int replySeq = request.seq();
        if (!request.harnessNotes().isEmpty()) {
            expect(RunRecord.Role.HARNESS, record.append(runId,
                    Entry.harness(request.seq(), String.join("\n", request.harnessNotes()))));
            replySeq++;
        }
        Optional<Entry> recorded = record.at(runId, replySeq);
        if (recorded.isPresent()) {
            return recovered(runId, expect(RunRecord.Role.ASSISTANT, recorded.get()), attempt);
        }

        ModelRequest call = contexts.build(runId, replySeq, request.scope(), request.subagent())
                .request(runId, request.subagent(), replyTokens);
        int seq = replySeq;
        ModelTurn turn = whileHeartbeating(activity,
                () -> gateway.call(call, seq, attempt, request.maxCostUsd()));

        Entry kept = expect(RunRecord.Role.ASSISTANT,
                record.append(runId, Entry.assistant(replySeq, turn.text(), turn.toolCalls())));
        boolean ours = kept.content().equals(turn.text()) && kept.toolCalls().equals(turn.toolCalls());
        return ours ? turn : recovered(runId, kept, attempt);
    }

    /** Runs the call on its own thread and heartbeats until it returns; interrupts it if the activity must stop. */
    private static ModelTurn whileHeartbeating(ActivityExecutionContext activity, Callable<ModelTurn> work) {
        var call = new FutureTask<>(work);
        Thread.ofVirtual().name("model-call-" + activity.getInfo().getActivityId()).start(call);
        try {
            while (true) {
                try {
                    return call.get(HEARTBEAT_EVERY_MILLIS, TimeUnit.MILLISECONDS);
                } catch (TimeoutException stillRunning) {
                    activity.heartbeat(null); // throws ActivityCanceledException once Temporal cancels the activity
                }
            }
        } catch (ExecutionException e) {
            throw failure(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // the worker is shutting down now
            throw Activity.wrap(e);
        } finally {
            call.cancel(true); // a no-op if the call returned; otherwise it interrupts the provider call
        }
    }

    private static RuntimeException failure(Throwable cause) {
        return switch (cause) {
            case ModelGateway.BudgetExhaustedException e ->
                    ApplicationFailure.newNonRetryableFailureWithCause(e.getMessage(), ModelGateway.BUDGET_EXHAUSTED, e);
            case ModelCallException e when !e.retryable() ->
                    ApplicationFailure.newNonRetryableFailureWithCause(e.getMessage(), BAD_REQUEST, e);
            case RuntimeException e -> e;
            case Error e -> throw e;
            default -> Activity.wrap(cause);
        };
    }

    /** A reply recorded by an earlier attempt, with what it cost (every attempt for its seq) from the trace. */
    private ModelTurn recovered(String runId, Entry reply, int attempt) {
        List<TraceEvent> calls = trace.events(runId).stream()
                .filter(e -> e.kind() == TraceEvent.Kind.MODEL_CALL && e.seq() == reply.seq()).toList();
        double cost = calls.stream().mapToDouble(TraceEvent::costUsd).sum();
        Optional<TraceEvent> answered = calls.reversed().stream()
                .filter(e -> e.usage() != null && e.usage().inputTokens() > 0).findFirst();
        Usage usage = answered.map(TraceEvent::usage).orElse(Usage.NONE);
        int answeredAttempt = answered.map(TraceEvent::attempt).orElse(attempt);
        return new ModelTurn(reply.seq(), reply.toolCalls(), reply.content(), usage, cost, cost, answeredAttempt);
    }

    /** The workflow chose a seq that already holds something else: a bug no retry can fix. */
    private static Entry expect(RunRecord.Role role, Entry entry) {
        if (entry.role() != role) {
            throw ApplicationFailure.newNonRetryableFailure("seq " + entry.seq() + " holds a " + entry.role()
                    + " message, not a " + role + " one", RECORD_CONFLICT);
        }
        return entry;
    }
}
