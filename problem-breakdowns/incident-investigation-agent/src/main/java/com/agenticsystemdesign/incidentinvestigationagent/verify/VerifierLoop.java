package com.agenticsystemdesign.incidentinvestigationagent.verify;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.ControlTools;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationActivities;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Preparation;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.TurnCalls;
import com.agenticsystemdesign.incidentinvestigationagent.sandbox.SandboxActivities;
import com.agenticsystemdesign.incidentinvestigationagent.temporal.ActivityStubs;
import com.agenticsystemdesign.incidentinvestigationagent.tools.AuthorKind;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.CancellationScope;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks one proposal, in workflow code: the timeline first (code, no model), then, if the investigation's version
 * runs the verifier, a model from a clean context (only the proposal and its evidence) with the read tools and the
 * sandbox experiment, until it gives a verdict or runs out of steps. Returns the verdict the report goes by
 * ({@link #reported}), or null when the timeline didn't contradict the proposal and the verifier is off.
 */
public final class VerifierLoop {

    private final VerifyActivities records = ActivityStubs.records(VerifyActivities.class);
    private final InvestigationActivities model = ActivityStubs.slow(InvestigationActivities.class);
    private final InvestigationActivities turns = ActivityStubs.records(InvestigationActivities.class);
    /**
     * Only the {@code sandbox} worker has Docker; with none polling, the call fails fast instead of waiting. Two
     * revisions at up to 60 s each fit the start-to-close; a second attempt only for a lost worker.
     */
    private final SandboxActivities sandbox = Workflow.newActivityStub(SandboxActivities.class,
            ActivityOptions.newBuilder()
                    .setTaskQueue(SandboxActivities.TASK_QUEUE)
                    .setScheduleToStartTimeout(Duration.ofSeconds(30))
                    .setStartToCloseTimeout(Duration.ofMinutes(3))
                    .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(2).build())
                    .build());

    public Verdict verify(Preparation prep, int proposalSeq, int maxSteps, int repairLimit) {
        Verdict timeline = records.timeline(prep.investigationId(), proposalSeq);
        if (timeline != null && timeline.verdict() == VerdictKind.CONTRADICTED) {
            return timeline;
        }
        return prep.verifier() ? reported(timeline, ask(prep, proposalSeq, maxSteps, repairLimit)) : null;
    }

    /**
     * The verdict the report goes by: the model's, but SUPPORTED needs the timeline too. A proposal that names a
     * change is SUPPORTED only if the timeline found the change went out by the time the errors began; if the timeline
     * couldn't tell, its UNRESOLVED verdict (and reason) stands, so the model's word alone never makes LIKELY.
     *
     * @param timeline the timeline's verdict, or null when the proposal names no change
     */
    static Verdict reported(Verdict timeline, Verdict model) {
        boolean timelinePassed = timeline == null || timeline.verdict() == VerdictKind.SUPPORTED;
        return model.verdict() == VerdictKind.SUPPORTED && !timelinePassed ? timeline : model;
    }

    /** The model verifier's verdict, saved; UNRESOLVED when it stops without one. */
    private Verdict ask(Preparation prep, int proposalSeq, int maxSteps, int repairLimit) {
        String inv = prep.investigationId();
        String author = records.openVerifier(inv, proposalSeq);
        var ctx = new ToolContext(inv, author, AuthorKind.VERIFIER, new Realm(prep.realm(), prep.asOf()),
                prep.alertAt());
        List<String> notes = new ArrayList<>();
        int repairs = 0;
        for (int step = 1; step <= maxSteps; step++) {
            StepDecision d = model.step(new StepRequest(inv, author, AuthorKind.VERIFIER, step, notes));
            notes = new ArrayList<>();
            switch (d.stop()) {
                case BUDGET, CONTEXT, MODEL_DOWN -> {
                    return records.noVerdict(inv, proposalSeq, "The verifier stopped: " + d.error());
                }
                case MALFORMED, EMPTY -> {
                    if (++repairs > repairLimit) {
                        return records.noVerdict(inv, proposalSeq, "The verifier's calls kept failing.");
                    }
                    notes.add("Harness: your last reply couldn't be used. Call a tool with valid JSON arguments.");
                    continue;
                }
                default -> { }
            }
            if (d.calls().isEmpty()) {
                return records.noVerdict(inv, proposalSeq, "The verifier answered without a verdict: " + d.text());
            }
            Verdict[] verdict = new Verdict[1];
            List<ToolOutcome> outcomes = TurnCalls.run(d.calls(), ctx, model, call -> {
                if (ControlTools.RUN_EXPERIMENT.equals(call.name())) {
                    return experiment(ctx, call);
                }
                VerifyActivities.Judged j = records.giveVerdict(inv, proposalSeq, call);
                verdict[0] = j.verdict();
                return j.outcome();
            });
            turns.appendResults(inv, author, step, outcomes);
            if (verdict[0] != null) {
                return verdict[0];
            }
            repairs = TurnCalls.repairs(repairs, outcomes);
            if (repairs > repairLimit) {
                return records.noVerdict(inv, proposalSeq, "The verifier's calls kept failing.");
            }
        }
        return records.noVerdict(inv, proposalSeq, "The verifier ran out of steps without a verdict.");
    }

    private ToolOutcome experiment(ToolContext ctx, ToolCall call) {
        try {
            return sandbox.experiment(ctx, call);
        } catch (ActivityFailure e) {
            if (CancellationScope.current().isCancelRequested()) {
                throw e;
            }
            return ToolOutcome.of(call, ToolOutcome.Status.ERROR,
                    "The sandbox couldn't run the experiment; judge from telemetry.");
        }
    }
}
