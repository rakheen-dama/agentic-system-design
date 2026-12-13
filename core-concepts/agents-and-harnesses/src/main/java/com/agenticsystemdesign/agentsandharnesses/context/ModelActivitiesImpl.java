package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.context.RunRecord.Entry;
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
import io.temporal.activity.Activity;
import io.temporal.failure.ApplicationFailure;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * One model turn as a Temporal activity, on the rate-limited {@code model-calls} queue.
 *
 * <p>Guarantees:
 * <ul>
 *   <li><b>Every call answered before the model is asked again.</b> The results the workflow carries for calls no
 *       tool activity answered (refused, failed for good, the subagent's findings) are recorded as tool results
 *       first, then the harness notes, then the reply: the seq layout in {@link ModelTurnRequest}.</li>
 *   <li><b>One reply per seq.</b> A retry that finds the reply recorded returns it without calling the model (its
 *       cost and usage come back from the trace). If two attempts race, the first recorded reply wins and both
 *       return it.</li>
 *   <li><b>A cancelled run stops paying.</b> The call runs on its own thread while this one heartbeats
 *       ({@link Heartbeat}); when Temporal cancels the activity (the hard deadline) or the worker dies, the call's
 *       thread is interrupted.</li>
 *   <li><b>No retry that can't help.</b> An exhausted budget and a bad request fail the activity for good.</li>
 * </ul>
 * It reads no limits from config: the reply size and the turn cap travel in the request, frozen with the run.
 */
@Component
public class ModelActivitiesImpl implements ModelActivities {

    static final String BAD_REQUEST = "ModelBadRequest";
    static final String RECORD_CONFLICT = "RunRecordConflict";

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
        int attempt = Activity.getExecutionContext().getInfo().getAttempt();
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
        int replySeq = seq;
        Optional<Entry> recorded = record.at(runId, replySeq);
        if (recorded.isPresent()) {
            return recovered(runId, expect(RunRecord.Role.ASSISTANT, recorded.get()), attempt);
        }

        Limits limits = request.limits();
        ModelRequest call = contexts.build(runId, replySeq, request.scope(), request.subagent(), limits.maxTurns())
                .request(runId, request.subagent(), limits.replyTokens());
        ModelTurn turn;
        try {
            turn = Heartbeat.whileRunning("model-call-" + runId + "-" + replySeq,
                    () -> gateway.call(call, replySeq, attempt, request.maxCostUsd()));
        } catch (RuntimeException e) {
            throw failure(e);
        }

        Entry kept = expect(RunRecord.Role.ASSISTANT,
                record.append(runId, Entry.assistant(replySeq, turn.text(), turn.toolCalls())));
        boolean ours = kept.content().equals(turn.text()) && kept.toolCalls().equals(turn.toolCalls());
        return ours ? turn : recovered(runId, kept, attempt);
    }

    private static RuntimeException failure(RuntimeException cause) {
        return switch (cause) {
            case ModelGateway.BudgetExhaustedException e ->
                    ApplicationFailure.newNonRetryableFailureWithCause(e.getMessage(), ModelGateway.BUDGET_EXHAUSTED, e);
            case ModelCallException e when !e.retryable() ->
                    ApplicationFailure.newNonRetryableFailureWithCause(e.getMessage(), BAD_REQUEST, e);
            default -> cause;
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
