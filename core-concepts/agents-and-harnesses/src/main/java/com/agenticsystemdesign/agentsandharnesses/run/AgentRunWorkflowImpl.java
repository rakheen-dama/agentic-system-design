package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.contracts.AdmissionActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChangeActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.Proposal;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.RebaseResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.RecordActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome.Status;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView.Phase;
import com.agenticsystemdesign.agentsandharnesses.contracts.Snapshot;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskRecord;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.Verdict;
import com.agenticsystemdesign.agentsandharnesses.contracts.VerifyActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import com.agenticsystemdesign.agentsandharnesses.run.RunLimits.Stop;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.CanceledFailure;
import io.temporal.failure.ChildWorkflowFailure;
import io.temporal.workflow.CancellationScope;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.Optional;

/**
 * One agent run, owned by Temporal: its state is its history, so it carries on whatever process dies, and while it
 * waits for a maintainer it holds no worker, only a durable timer.
 * <ol>
 *   <li>Records the task (seq 0) and takes one of the requester's slots. It holds the slot only while it works:
 *       it gives it back before it waits for a maintainer and takes one again to rebase. The slot row expires at
 *       the run's execution deadline, so not even a run killed without its cleanup can hold it for good.</li>
 *   <li>Runs the {@link AgentLoop} under the limits frozen in its {@code TaskSpec}: turns, money, repeats, failed
 *       calls, and two deadlines on <i>active</i> time ({@link ActiveClock}).</li>
 *   <li>After {@code finish_task}, on a run that may propose: snapshot, verify on the verifier's own queue, and only
 *       if VERIFIED, propose and wait for a maintainer's {@code decide} Update for that exact hash.</li>
 *   <li>Once an approval is accepted, records it and publishes with the key {@code runId:hash}, onto the approved
 *       base only, in a scope a cancellation can't stop. If the base moved: rebase, re-verify, propose the new hash
 *       and wait again, at most {@link RunLimits#MAX_REBASES} times.</li>
 *   <li>However it ends (even cancelled, or failed), releases the slot (a few attempts: the row expires anyway) and
 *       then saves the outcome with its findings, in a detached scope that a cancellation can't stop. The outcome
 *       reports the spend the trace metered, beside what the budget counted.</li>
 * </ol>
 * Deterministic: workflow time and timers only, no randomness, no config reads: every setting it uses is frozen in
 * its {@code TaskSpec}, so a config change can't reach a running (or waiting) run.
 */
public class AgentRunWorkflowImpl implements AgentRunWorkflow {

    private final RecordActivities records = Workflow.newActivityStub(RecordActivities.class,
            ActivityPolicies.records());
    private final AdmissionActivities admission = Workflow.newActivityStub(AdmissionActivities.class,
            ActivityPolicies.admission());
    private final AdmissionActivities slotRelease = Workflow.newActivityStub(AdmissionActivities.class,
            ActivityPolicies.slotRelease());
    private final ChangeActivities changes = Workflow.newActivityStub(ChangeActivities.class,
            ActivityPolicies.changes());
    private final ChangeActivities publisher = Workflow.newActivityStub(ChangeActivities.class,
            ActivityPolicies.publish());
    private final VerifyActivities verifier = Workflow.newActivityStub(VerifyActivities.class,
            ActivityPolicies.verify());

    private TaskSpec spec;
    private String runId;
    private ActiveClock clock;
    private AgentLoop loop;
    private Phase phase = Phase.ADMITTING;
    private WorkspaceRef workspace;
    private Verdict verdict;
    private Proposal pendingProposal;
    private Decision decision;
    private RunOutcome outcome;
    private long slotExpiresAtMillis;

    @Override
    public RunOutcome run(TaskSpec spec) {
        this.spec = spec;
        this.runId = Workflow.getInfo().getWorkflowId();
        this.workspace = new WorkspaceRef(runId, spec.baseRevision(), 0);
        this.clock = new ActiveClock(spec.limits(), CancellationScope.current());
        this.loop = new AgentLoop(runId, spec.issueId(), spec.scope(), spec.limits(), workspace, false);
        this.slotExpiresAtMillis = executionDeadlineMillis();

        CanceledFailure cancelled = null;
        try {
            records.recordTask(new TaskRecord(runId, spec.issueId(), null, false));
            takeSlot();
            runToTheEnd();
        } catch (CanceledFailure | ActivityFailure | ChildWorkflowFailure e) {
            if (!CancellationScope.current().isCancelRequested()) {
                end(Status.INCOMPLETE, "a harness step failed for good: " + Failures.reason(e));
            } else {
                cancelled = e instanceof CanceledFailure c ? c : new CanceledFailure("run cancelled");
                end(Status.CANCELLED, "cancelled by request");
            }
        } finally {
            if (outcome == null) {
                end(Status.INCOMPLETE, "the run failed"); // anything else that ends the workflow
            }
            RunOutcome last = outcome;
            Workflow.newDetachedCancellationScope(() -> {
                try {
                    slotRelease.releaseSlot(spec.requester().name(), runId); // first: a failing save can't hold it
                } catch (ActivityFailure gaveUp) {
                    // a few attempts only: the slot row expires at the run's deadline anyway, the outcome must be saved
                } finally {
                    outcome = records.saveOutcome(runId, spec, last); // with the spend the trace metered
                }
            }).run();
        }
        if (cancelled != null) {
            throw cancelled;
        }
        return outcome;
    }

    /**
     * When Temporal closes this run whatever happens to it: its start plus its execution timeout (set at intake from
     * {@link RunLimits#executionTimeout}; derived the same way for a run started without one).
     */
    private long executionDeadlineMillis() {
        Duration timeout = Workflow.getInfo().getWorkflowExecutionTimeout();
        if (timeout == null || timeout.isZero()) {
            timeout = RunLimits.executionTimeout(spec.limits());
        }
        return Workflow.getInfo().getRunStartedTimestampMillis() + timeout.toMillis();
    }

    /** Waits (not active time) for one of the requester's slots; it frees itself at the run's deadline. */
    private void takeSlot() {
        admission.acquireSlot(spec.requester().name(), runId, slotExpiresAtMillis);
    }

    private void runToTheEnd() {
        phase = Phase.RUNNING;
        Stop stop = clock.runActive(() -> loop.run(clock)).orElse(Stop.HARD_DEADLINE);
        workspace = loop.workspace();
        if (stop == Stop.HARD_DEADLINE) {
            loop.stoppedAtHardDeadline();
        }
        if (stop != Stop.FINISHED) {
            end(stop.status(), "stopped: " + stop);
        } else if (!spec.scope().mayPropose()) {
            end(Status.DONE, "investigated: " + loop.summary());
        } else {
            proposeAndPublish();
        }
    }

    /** From a finished workspace to a published change, asking a maintainer for every new hash. */
    private void proposeAndPublish() {
        int rebases = 0;
        while (true) {
            phase = Phase.VERIFYING;
            Optional<Proposal> proposed = clock.runActive(() -> propose(workspace));
            if (proposed.isEmpty()) {
                end(Status.INCOMPLETE, "stopped: " + Stop.HARD_DEADLINE + " during verification");
                return;
            }
            Proposal proposal = proposed.get();
            if (!proposal.verdict().verified()) {
                end(proposal.verdict().kind() == Verdict.Kind.NOT_FIXED ? Status.NOT_FIXED : Status.UNVERIFIED,
                        "verifier: " + proposal.verdict().messageForModel());
                return;
            }
            admission.releaseSlot(spec.requester().name(), runId); // waiting for a person uses no slot
            Optional<Decision> decided = awaitDecision(proposal);
            if (decided.isEmpty()) {
                end(Status.APPROVAL_EXPIRED, "nobody decided within " + spec.limits().approvalTimeoutSeconds()
                        + " s");
                return;
            }
            if (!decided.get().approved()) {
                clock.countActive(() -> {
                    changes.recordDecision(proposal, decided.get());
                    return null;
                });
                end(Status.REJECTED, "rejected by " + decided.get().decidedBy().name() + ": "
                        + decided.get().comment());
                return;
            }
            phase = Phase.PUBLISHING;
            PublishResult published = clock.countActive(() -> recordAndPublish(proposal, decided.get()));
            if (published.kind() != PublishResult.Kind.BASE_MOVED) {
                end(Status.DONE, "published " + proposal.snapshotHash() + " as " + published.revision()
                        + ", approved by " + decided.get().decidedBy().name());
                return;
            }
            if (++rebases > RunLimits.MAX_REBASES) {
                end(Status.INCOMPLETE, "the base moved again (" + published.currentHead() + ") after "
                        + RunLimits.MAX_REBASES + " rebases: submit the issue again");
                return;
            }
            loop.notes().add("base moved from " + proposal.baseRevision() + " to " + published.currentHead()
                    + "; rebasing and verifying again");
            phase = Phase.ADMITTING;
            takeSlot();
            phase = Phase.VERIFYING;
            Optional<RebaseResult> rebased = clock.runActive(() ->
                    changes.rebase(runId, workspace, published.currentHead()));
            if (rebased.isEmpty()) {
                end(Status.INCOMPLETE, "stopped: " + Stop.HARD_DEADLINE + " during the rebase");
                return;
            }
            if (rebased.get().kind() == RebaseResult.Kind.CONFLICT) {
                loop.notes().add("rebase conflict: " + rebased.get().conflict());
                end(Status.INCOMPLETE, "the approved change no longer applies to " + published.currentHead());
                return;
            }
            workspace = rebased.get().workspace();
        }
    }

    /** Snapshot and verify; save the proposal only if VERIFIED (only a verified change is ever proposed). */
    private Proposal propose(WorkspaceRef ref) {
        Snapshot snapshot = changes.snapshot(runId, ref);
        try {
            verdict = verifier.verify(spec.issueId(), snapshot.hash());
        } catch (ActivityFailure e) {
            if (Failures.cancelled(e)) {
                throw e;
            }
            verdict = new Verdict(Verdict.Kind.UNVERIFIED, 0, 0, 0, "the verifier could not run");
        }
        loop.notes().add("verified " + snapshot.hash() + ": " + verdict.kind());
        var proposal = new Proposal(runId, snapshot.hash(), snapshot.baseRevision(), spec.scope().destination(),
                verdict);
        if (verdict.verified()) {
            changes.saveProposal(proposal);
        }
        return proposal;
    }

    /** Waits on a durable timer, holding no worker and no active time. Empty if nobody decided in time. */
    private Optional<Decision> awaitDecision(Proposal proposal) {
        decision = null;
        pendingProposal = proposal;
        phase = Phase.AWAITING_APPROVAL;
        try {
            Workflow.await(Duration.ofSeconds(spec.limits().approvalTimeoutSeconds()), () -> decision != null);
        } catch (CanceledFailure cancelled) {
            if (decision == null || !decision.approved()) {
                throw cancelled;
            }
            // An approval accepted in the same moment as the cancel: its maintainer was told "publishing".
        } finally {
            pendingProposal = null;
        }
        return Optional.ofNullable(decision);
    }

    /**
     * Once an approval is accepted (its maintainer was told "publishing"), recording it and publishing run to their
     * end: neither the deadline nor a cancellation stops them halfway, and a code host that is down is waited out
     * ({@link ActivityPolicies#publish()}).
     */
    private PublishResult recordAndPublish(Proposal proposal, Decision approved) {
        PublishResult[] result = new PublishResult[1];
        Workflow.newDetachedCancellationScope(() -> {
            changes.recordDecision(proposal, approved);
            result[0] = publisher.publish(runId + ":" + proposal.snapshotHash(), proposal, approved.decidedBy().name());
        }).run();
        return result[0];
    }

    @Override
    public void validateDecide(Decision decision) {
        Proposal pending = pendingProposal;
        if (pending == null) {
            throw new IllegalStateException("no proposal is waiting for a decision");
        }
        if (decision == null || decision.decidedBy() == null || decision.snapshotHash() == null) {
            throw new IllegalArgumentException("a decision names a snapshot hash and who decided");
        }
        if (!decision.snapshotHash().equals(pending.snapshotHash())) {
            throw new IllegalArgumentException("the pending proposal is " + pending.snapshotHash() + ", not "
                    + decision.snapshotHash());
        }
        // By name, against the list frozen at intake: the role in the payload is whatever its sender wrote. A
        // maintainer may approve a run they asked for themselves: the requester role carries no extra trust, and
        // the change was verified by the harness's own checks before anyone was asked.
        String name = decision.decidedBy().name();
        boolean maintainer = spec.maintainers().contains(name);
        boolean suiteBotOnAnEvalRun = spec.eval() && name.equals(spec.suiteBot());
        if (!maintainer && !suiteBotOnAnEvalRun) {
            throw new IllegalArgumentException(decision.decidedBy().name() + " may not decide this proposal");
        }
    }

    @Override
    public String decide(Decision decision) {
        this.decision = decision;
        this.pendingProposal = null; // a second decision finds nothing pending and is refused
        return decision.approved() ? "publishing" : "rejected";
    }

    @Override
    public RunView view() {
        if (spec == null) {
            return new RunView(Workflow.getInfo().getWorkflowId(), Phase.ADMITTING, 0, 0, 0, 0, null, null, null,
                    null, null);
        }
        return new RunView(runId, phase, loop.turns(), loop.spentUsd(), loop.reservedUsd(), clock.activeSeconds(),
                spec.scope(), spec.limits(), phase == Phase.RUNNING ? loop.workspace() : workspace, pendingProposal,
                outcome);
    }

    private void end(Status status, String summary) {
        var findings = new Findings(loop.notes(), loop.lastText(), verdict, loop.spentUsd(), loop.reservedUsd());
        outcome = new RunOutcome(status, summary, findings, loop.spentUsd(), loop.reservedUsd(), loop.turns());
        phase = Phase.FINISHED;
        pendingProposal = null; // a run that ended (even cancelled mid-wait) accepts no decision
    }
}
