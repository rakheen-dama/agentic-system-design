package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Delegation;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadAssignment;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadResult;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Outcome;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Preparation;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Recorded;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import com.agenticsystemdesign.incidentinvestigationagent.notify.NotifyActivities;
import com.agenticsystemdesign.incidentinvestigationagent.notify.ReportLabel;
import com.agenticsystemdesign.incidentinvestigationagent.notify.UpdateResult;
import com.agenticsystemdesign.incidentinvestigationagent.temporal.ActivityStubs;
import com.agenticsystemdesign.incidentinvestigationagent.tools.AuthorKind;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.verify.Verdict;
import com.agenticsystemdesign.incidentinvestigationagent.verify.VerdictKind;
import com.agenticsystemdesign.incidentinvestigationagent.verify.VerifierLoop;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ChildWorkflowFailure;
import io.temporal.workflow.Async;
import io.temporal.workflow.CancellationScope;
import io.temporal.workflow.ChildWorkflowOptions;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * One investigation, owned by Temporal (its state is its history, so it carries on whatever worker dies):
 * <ol>
 *   <li>prepare (limits frozen), the head start (harness lookups saved as evidence), the initial assessment;</li>
 *   <li>the lead loop in a cancellation scope: a model step (reply saved before any tool runs), the turn's read
 *       tools in parallel, control tools (findings, delegation to child workflows, a conclusion that is verified);
 *       beside it, the update loop that keeps responders posted;</li>
 *   <li>the limits: soft (a note, no new leads), hard (a durable timer, a refused budget): the scope is cancelled,
 *       children included, the budget closed, and the report is built from saved findings with no model call;</li>
 *   <li>the report, labelled by the verdict: LIKELY only on a SUPPORTED verdict, SUSPECTED when it couldn't be
 *       verified, UNRESOLVED without a surviving cause, INCOMPLETE at the hard limit.</li>
 * </ol>
 */
public class InvestigationWorkflowImpl implements InvestigationWorkflow {

    static final String LEAD = "lead";
    static final String NUDGE = "Harness: you replied without calling a tool. Investigate with the tools, or call "
            + "conclude (saying what is unresolved if you can't find the cause). Another reply without a tool ends "
            + "the investigation as unresolved.";

    /** How the lead loop ended. {@code hard}: the budget is closed and the report says INCOMPLETE. */
    private record End(ReportLabel label, Integer proposalSeq, String verdict, String why, boolean hard) {

        static End hard(String why) {
            return new End(ReportLabel.INCOMPLETE, null, null, "Stopped at a hard limit: " + why + ".", true);
        }

        static End unresolved(String why) {
            return new End(ReportLabel.UNRESOLVED, null, null, why, false);
        }
    }

    private final InvestigationActivities records = ActivityStubs.records(InvestigationActivities.class);
    private final InvestigationActivities model = ActivityStubs.slow(InvestigationActivities.class);
    private final NotifyActivities notify = ActivityStubs.slow(NotifyActivities.class); // the summarizer is a model call
    private final Set<String> attached = new LinkedHashSet<>(); // a re-sent signal (an intake retry) counts once
    private Preparation prep;
    private InvestigationLimits limits;
    private VerifierLoop verifier;
    private long startedAt;
    private long lastPostedAt;
    private double budgetUsed;
    private boolean finished;
    private String phase = "STARTING";
    private int step;
    private int round;
    private int leadsAssigned;
    private int verifyRounds;
    private End end;

    @Override
    public Outcome run(String investigationId) {
        prep = records.prepare(investigationId);
        limits = InvestigationLimits.of(prep.limits());
        verifier = new VerifierLoop();
        startedAt = Workflow.currentTimeMillis();
        records.headStart(investigationId);
        UpdateResult first = notify.initialAssessment(investigationId);
        lastPostedAt = Workflow.currentTimeMillis();
        Promise<Void> updates = Async.procedure(this::updateLoop, first.findingsVersion());

        phase = "INVESTIGATING";
        List<Promise<End>> lead = new ArrayList<>();
        CancellationScope work = Workflow.newCancellationScope(() -> lead.add(Async.function(this::investigate)));
        work.run();
        Promise<Void> hardTimer = Workflow.newTimer(Duration.ofMillis(limits.untilHard(elapsed())));
        Promise.anyOf(lead.getFirst(), hardTimer).exceptionally(failure -> null).get();
        End ended;
        if (!lead.getFirst().isCompleted()) {
            work.cancel(); // the lead step, its tools, its children and the verifier stop now
            ended = End.hard("the time limit of " + Duration.ofMillis(limits.hardMillis()) + " passed");
        } else {
            ended = lead.getFirst().exceptionally(failure -> End.hard("a step failed for good ("
                    + failure.getMessage() + ")")).get();
        }
        if (ended.hard()) {
            records.closeBudget(investigationId, ended.why());
        }
        finished = true;
        updates.get(); // an update in flight lands before the report, never after it
        phase = ended.label().name();
        notify.finalReport(investigationId,
                records.report(investigationId, ended.label(), ended.proposalSeq(), ended.verdict(), ended.why()));
        InvestigationStatus status = ended.label() == ReportLabel.INCOMPLETE ? InvestigationStatus.INCOMPLETE
                : InvestigationStatus.REPORTED;
        records.finish(investigationId, status);
        return new Outcome(status, ended.label().name());
    }

    /** Beside the investigation: new findings may be worth an update; silence gets a heartbeat (no model call). */
    private void updateLoop(int version) {
        Duration interval = Duration.ofMillis(prep.limits().updateIntervalMillis());
        while (!Workflow.await(interval, () -> finished)) {
            try {
                UpdateResult r = notify.maybeUpdate(prep.investigationId(), version);
                version = r.findingsVersion();
                if (r.posted()) {
                    lastPostedAt = Workflow.currentTimeMillis();
                } else if (Workflow.currentTimeMillis() - lastPostedAt >= prep.limits().heartbeatMillis()) {
                    notify.heartbeat(prep.investigationId());
                    lastPostedAt = Workflow.currentTimeMillis();
                }
            } catch (ActivityFailure e) {
                // an update that failed for good is skipped; the next tick tries again
            }
        }
    }

    // ── The lead loop ────────────────────────────────────────────────────────

    private End investigate() {
        String inv = prep.investigationId();
        var ctx = new ToolContext(inv, LEAD, AuthorKind.LEAD, new Realm(prep.realm(), prep.asOf()), prep.alertAt());
        List<String> notes = new ArrayList<>();
        boolean softNoted = false;
        boolean nudged = false;
        int repairs = 0;
        while (step < prep.limits().maxLeadSteps()) {
            if (!softNoted && limits.soft(elapsed(), budgetUsed)) {
                notes.add(InvestigationLimits.SOFT_NOTE);
                softNoted = true;
            }
            step++;
            StepDecision d = model.step(new StepRequest(inv, LEAD, AuthorKind.LEAD, step, notes));
            notes = new ArrayList<>();
            budgetUsed = d.budgetUsed();
            switch (d.stop()) {
                case BUDGET -> {
                    return End.hard("the budget refused the next model call (" + d.error() + ")");
                }
                case CONTEXT, MODEL_DOWN -> {
                    return End.hard("the model could not continue (" + d.error() + ")");
                }
                case MALFORMED, EMPTY -> {
                    if (++repairs > prep.limits().repairLimit()) {
                        return End.unresolved("The lead's replies kept failing (repair limit).");
                    }
                    notes.add("Harness: your last reply couldn't be used ("
                            + (d.error() == null ? "it was empty" : d.error()) + "). Call a tool with valid JSON.");
                    continue;
                }
                default -> { }
            }
            if (d.calls().isEmpty()) {
                if (nudged) {
                    return End.unresolved("The lead ended without a conclusion: " + d.text());
                }
                nudged = true;
                notes.add(NUDGE);
                continue;
            }
            List<ToolOutcome> outcomes = TurnCalls.run(d.calls(), ctx, model, this::control);
            records.appendResults(inv, LEAD, step, outcomes);
            if (end != null) {
                return end;
            }
            int invalid = TurnCalls.invalid(outcomes);
            repairs = invalid == 0 ? 0 : repairs + invalid;
            if (repairs > prep.limits().repairLimit()) {
                return End.unresolved("The lead's calls kept failing (repair limit).");
            }
        }
        return End.unresolved("The lead ran out of steps without a conclusion.");
    }

    private ToolOutcome control(ToolCall call) {
        return switch (call.name()) {
            case ControlTools.RECORD_FINDING -> records.recordFinding(prep.investigationId(), LEAD, call);
            case ControlTools.DELEGATE_LEADS -> delegate(call);
            default -> concludeAndVerify(call);
        };
    }

    /** Independent leads as parallel child workflows; the lead gets their statements, never their transcripts. */
    private ToolOutcome delegate(ToolCall call) {
        String refusal = limits.delegationRefusal(limits.soft(elapsed(), budgetUsed), round);
        if (refusal != null) {
            return CallArgs.refused(call, refusal);
        }
        Delegation delegation = records.assignLeads(prep, round + 1, leadsAssigned + 1, call);
        if (delegation.refusal() != null) {
            return delegation.refusal();
        }
        round++;
        leadsAssigned += delegation.leads().size();
        List<Promise<LeadResult>> running = new ArrayList<>();
        for (LeadAssignment lead : delegation.leads()) {
            LeadWorkflow child = Workflow.newChildWorkflowStub(LeadWorkflow.class,
                    ChildWorkflowOptions.newBuilder().setWorkflowId(LeadWorkflow.id(lead)).build());
            running.add(Async.function(child::run, lead));
        }
        List<String> lines = new ArrayList<>();
        for (int k = 0; k < running.size(); k++) {
            LeadAssignment lead = delegation.leads().get(k);
            LeadResult r;
            try {
                r = running.get(k).get();
            } catch (ChildWorkflowFailure e) {
                if (CancellationScope.current().isCancelRequested()) {
                    throw e;
                }
                records.closeLead(lead, "the subagent failed");
                r = new LeadResult(lead.leadNo(), "UNRESOLVED", "the subagent failed", List.of());
            }
            lines.add("Lead %d (%s: \"%s\"): %s. %s%s".formatted(lead.leadNo(), lead.service(), lead.question(),
                    r.status(), r.statement(), r.evidenceSeqs().isEmpty() ? "" : " Evidence: " + r.evidenceSeqs()
                            .stream().map(s -> "\"" + Evidence.ref(s) + "\"").collect(Collectors.joining(", "))));
        }
        return CallArgs.ok(call, String.join("\n", lines));
    }

    /** Saves the proposal and checks it; SUPPORTED, UNRESOLVED or no verifier end the loop, CONTRADICTED doesn't. */
    private ToolOutcome concludeAndVerify(ToolCall call) {
        String inv = prep.investigationId();
        Recorded proposal = records.conclude(inv, LEAD, call);
        if (!proposal.saved()) {
            return proposal.outcome();
        }
        int seq = proposal.seq();
        phase = "VERIFYING";
        records.setStatus(inv, InvestigationStatus.VERIFYING);
        Verdict v = verifier.verify(prep, seq, prep.limits().maxSubSteps(), prep.limits().repairLimit());
        records.setStatus(inv, InvestigationStatus.INVESTIGATING);
        phase = "INVESTIGATING";
        if (v == null) {
            end = new End(ReportLabel.SUSPECTED, seq, null, "Not verified: this version runs without the verifier.",
                    false);
            return CallArgs.ok(call, "Proposal " + seq + " recorded (not verified).");
        }
        String said = "%s (checked by %s): %s".formatted(v.verdict(), v.checkedBy(), v.reason());
        switch (v.verdict()) {
            case SUPPORTED -> end = new End(ReportLabel.LIKELY, seq, v.verdict().name(), "Verified: " + said, false);
            case UNRESOLVED -> end = new End(ReportLabel.SUSPECTED, seq, v.verdict().name(),
                    "Not confirmed: " + said, false);
            case CONTRADICTED -> {
                if (++verifyRounds >= prep.limits().maxVerifyRounds()) {
                    end = End.unresolved("Every proposed cause was contradicted; the last: " + said);
                }
            }
        }
        String cited = v.evidenceSeqs().stream().map(s -> "\"" + Evidence.ref(s) + "\"")
                .collect(Collectors.joining(", "));
        return CallArgs.ok(call, "Proposal " + seq + ": " + said + (cited.isEmpty() ? "" : " Evidence: " + cited)
                + (v.verdict() == VerdictKind.CONTRADICTED && end == null ? ". The proposal is rejected: keep investigating and conclude again." : ""));
    }

    private long elapsed() {
        return Workflow.currentTimeMillis() - startedAt;
    }

    @Override
    public void alertAttached(String alertId) {
        attached.add(alertId);
    }

    @Override
    public Status status() {
        return new Status(phase, step, round, 1 + attached.size());
    }
}
