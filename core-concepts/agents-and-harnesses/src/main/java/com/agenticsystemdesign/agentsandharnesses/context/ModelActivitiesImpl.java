package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.context.RunRecord.Entry;
import com.agenticsystemdesign.agentsandharnesses.contracts.FailureTypes;
import com.agenticsystemdesign.agentsandharnesses.contracts.HarnessResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurn;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurnRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway;
import com.agenticsystemdesign.agentsandharnesses.temporal.Heartbeat;
import io.temporal.client.ActivityCompletionException;
import io.temporal.failure.ApplicationFailure;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * One attempt at a model turn as a Temporal activity, on the rate-limited {@code model-calls} queue. The workflow
 * makes the attempts (this activity is never retried by Temporal), so it decides, with the money that is left.
 *
 * <p>Guarantees:
 * <ul>
 *   <li><b>Every call answered before the model is asked again.</b> The results the workflow carries for calls no
 *       tool activity answered (refused, failed for good, the subagent's findings) are recorded as tool results
 *       first, then the harness notes, then the reply: the seq layout in {@link ModelTurnRequest}.</li>
 *   <li><b>One reply per seq.</b> An attempt that finds the reply recorded returns it without calling the model, at
 *       no cost (the attempt that recorded it was charged). If two attempts race, the first recorded reply wins.</li>
 *   <li><b>The workflow always knows what an attempt may have cost.</b> The attempt's reservation (tries x worst
 *       case, {@link ModelGateway#reserve}) is heartbeated to the server before anything is sent, so a dead worker's
 *       attempt is charged that and no guess. A failure carries what the attempt was charged as its details: nothing
 *       for a failure before the call (no price, no task, a recording conflict).</li>
 *   <li><b>A cancelled run stops paying.</b> The call runs on its own thread while this one heartbeats
 *       ({@link Heartbeat}); when Temporal cancels the activity (the hard deadline) or the worker dies, the call's
 *       thread is interrupted, and its try is still logged.</li>
 *   <li><b>Failures are typed</b> ({@link FailureTypes}): an exhausted budget, a bad request and a harness bug are
 *       final; a tool call the provider couldn't parse is final for the attempt, and the workflow answers it like a
 *       failed call; anything else may succeed on another attempt.</li>
 * </ul>
 * It reads no limits from config: the reply size and the turn cap travel in the request, frozen with the run.
 */
@Component
public class ModelActivitiesImpl implements ModelActivities {

    private final RunRecord record;
    private final ToolResults results;
    private final ContextBuilder contexts;
    private final ModelGateway gateway;
    private final Trace trace;

    public ModelActivitiesImpl(RunRecord record, ToolResults results, ContextBuilder contexts, ModelGateway gateway,
                               Trace trace) {
        this.record = record;
        this.results = results;
        this.contexts = contexts;
        this.gateway = gateway;
        this.trace = trace;
    }

    @Override
    public ModelTurn nextTurn(ModelTurnRequest request) {
        String runId = request.runId();
        ModelGateway.Attempt priced = null;
        try {
            int replySeq = recordCarried(request);
            Optional<Entry> recorded = record.at(runId, replySeq);
            if (recorded.isPresent()) {
                return recovered(runId, expect(RunRecord.Role.ASSISTANT, recorded.get()));
            }
            Limits limits = request.limits();
            ModelRequest call = contexts.build(runId, replySeq, request.scope(), request.subagent(), limits.maxTurns())
                    .request(runId, request.subagent(), limits.replyTokens());
            priced = gateway.reserve(call, request.maxCostUsd());
            ModelGateway.Attempt attempt = priced;
            ModelTurn turn = Heartbeat.whileRunning("model-call-" + runId + "-" + replySeq, attempt.reservedUsd(),
                    () -> attempt.call(replySeq, request.attempt()));

            Entry kept = expect(RunRecord.Role.ASSISTANT,
                    record.append(runId, Entry.assistant(replySeq, turn.text(), turn.toolCalls())));
            // Another attempt recorded first: its reply stands, and this attempt still paid for its own.
            return new ModelTurn(kept.seq(), kept.toolCalls(), kept.content(), turn.usage(), turn.costUsd(),
                    turn.worstCaseUsd(), turn.attempt());
        } catch (ActivityCompletionException cancelledOrShutDown) {
            throw cancelledOrShutDown; // Temporal's own: the workflow charges a call that never came back its cap
        } catch (RuntimeException e) {
            throw failure(e, priced == null ? 0 : priced.chargedUsd());
        }
    }

    /** Records the carried tool results and the harness notes at their seqs; returns the reply's seq. */
    private int recordCarried(ModelTurnRequest request) {
        String runId = request.runId();
        int seq = request.seq();
        for (HarnessResult result : request.toolResults()) {
            results.record(runId, seq, result.callId(), result.toolName(), result.text());
            expect(RunRecord.Role.TOOL, record.at(runId, seq).orElseThrow());
            seq++;
        }
        if (!request.harnessNotes().isEmpty()) {
            expect(RunRecord.Role.HARNESS, record.append(runId,
                    Entry.harness(seq, String.join("\n", request.harnessNotes()))));
            seq++;
        }
        return seq;
    }

    /** A typed failure carrying what this attempt was charged, for the workflow to count. */
    private static ApplicationFailure failure(RuntimeException cause, double chargedUsd) {
        String message = cause.getMessage();
        return switch (cause) {
            case ModelGateway.BudgetExhaustedException e ->
                    ApplicationFailure.newNonRetryableFailureWithCause(message, FailureTypes.BUDGET_EXHAUSTED, e,
                            chargedUsd);
            case ModelCallException e when e.kind() == ModelCallException.Kind.MALFORMED_TOOL_CALL ->
                    ApplicationFailure.newNonRetryableFailureWithCause(message, FailureTypes.MODEL_TOOL_CALL_MALFORMED,
                            e, chargedUsd);
            case ModelCallException e when !e.retryable() ->
                    ApplicationFailure.newNonRetryableFailureWithCause(message, FailureTypes.MODEL_BAD_REQUEST, e,
                            chargedUsd);
            case RecordConflictException e ->
                    ApplicationFailure.newNonRetryableFailureWithCause(message, FailureTypes.RECORD_CONFLICT, e,
                            chargedUsd);
            case IllegalStateException e -> harnessBug(e, chargedUsd);         // no price, no task at seq 0
            case IllegalArgumentException e -> harnessBug(e, chargedUsd);
            case NoSuchElementException e -> harnessBug(e, chargedUsd);
            default -> ApplicationFailure.newFailureWithCause(message, FailureTypes.MODEL_CALL_FAILED, cause,
                    chargedUsd);
        };
    }

    private static ApplicationFailure harnessBug(RuntimeException cause, double chargedUsd) {
        return ApplicationFailure.newNonRetryableFailureWithCause(cause.getMessage(), FailureTypes.HARNESS_BUG, cause,
                chargedUsd);
    }

    /**
     * A reply an earlier attempt recorded, with its usage from the trace. It costs this attempt nothing: the attempt
     * that recorded it was charged.
     */
    private ModelTurn recovered(String runId, Entry reply) {
        Optional<TraceEvent> answered = trace.events(runId).stream()
                .filter(e -> e.kind() == TraceEvent.Kind.MODEL_CALL && e.seq() == reply.seq())
                .filter(e -> e.usage() != null && e.usage().inputTokens() > 0)
                .reduce((first, second) -> second);
        Usage usage = answered.map(TraceEvent::usage).orElse(Usage.NONE);
        int answeredAttempt = answered.map(TraceEvent::attempt).orElse(0);
        return new ModelTurn(reply.seq(), reply.toolCalls(), reply.content(), usage, 0, 0, answeredAttempt);
    }

    /** The workflow chose a seq that already holds something else: a bug no retry can fix. */
    private static Entry expect(RunRecord.Role role, Entry entry) {
        if (entry.role() != role) {
            throw new RecordConflictException("seq " + entry.seq() + " holds a " + entry.role() + " message, not a "
                    + role + " one");
        }
        return entry;
    }

    private static final class RecordConflictException extends RuntimeException {

        RecordConflictException(String message) {
            super(message);
        }
    }
}
