package com.agenticsystemdesign.agentsandharnesses.support;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChangeActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Proposal;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.RebaseResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.Snapshot;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The real change activities, with one fault the tests can arm: the next publish commits, then its worker "dies"
 * before the result reaches Temporal (the activity throws). Temporal retries it, and the retry must find the
 * publication the first attempt made rather than make a second one.
 */
public class PublishCrash implements ChangeActivities {

    /** What the crashed attempt throws: retryable, like a lost worker. */
    public static final class Crashed extends RuntimeException {

        Crashed() {
            super("the worker died after the publish committed (injected)");
        }
    }

    private final ChangeActivities real;
    private final AtomicBoolean armed = new AtomicBoolean();

    public PublishCrash(ChangeActivities real) {
        this.real = real;
    }

    /** The next publish crashes once, after it committed. */
    public void crashOnceAfterCommit() {
        armed.set(true);
    }

    /** Back to publishing normally. */
    public void disarm() {
        armed.set(false);
    }

    @Override
    public PublishResult publish(String idempotencyKey, Proposal proposal, String approvedBy) {
        PublishResult result = real.publish(idempotencyKey, proposal, approvedBy);
        if (armed.compareAndSet(true, false)) {
            throw new Crashed();
        }
        return result;
    }

    @Override
    public Snapshot snapshot(String runId, WorkspaceRef workspace) {
        return real.snapshot(runId, workspace);
    }

    @Override
    public void saveProposal(Proposal proposal) {
        real.saveProposal(proposal);
    }

    @Override
    public void recordDecision(Proposal proposal, Decision decision) {
        real.recordDecision(proposal, decision);
    }

    @Override
    public RebaseResult rebase(String runId, WorkspaceRef workspace, String newBase) {
        return real.rebase(runId, workspace, newBase);
    }
}
