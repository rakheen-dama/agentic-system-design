package com.agenticsystemdesign.agentsandharnesses.contracts;

import io.temporal.activity.ActivityInterface;

/** From a finished workspace to a published change, on the {@link TaskQueues#AGENT_RUNS} queue. */
@ActivityInterface(namePrefix = "Change")
public interface ChangeActivities {

    /** Freezes the workspace: hash, tree and diff. The same workspace always gives the same hash. */
    Snapshot snapshot(String runId, WorkspaceRef workspace);

    /** Stores the proposal a maintainer will be shown. Idempotent per (run, hash). */
    void saveProposal(Proposal proposal);

    /**
     * Records a maintainer's accepted decision on the proposal (APPROVED or REJECTED, by whom, why), so the proposal
     * a reader is shown never stays PENDING after it was decided. Idempotent per (run, hash).
     */
    void recordDecision(Proposal proposal, Decision decision);

    /**
     * Publishes the approved snapshot to the proposal's destination, only if the destination is still at the
     * approved base (compare-and-set), at most once per {@code idempotencyKey} ({@code runId:snapshotHash}).
     *
     * @param approvedBy the maintainer whose decision allowed it
     */
    PublishResult publish(String idempotencyKey, Proposal proposal, String approvedBy);

    /** Replays the run's recorded edits on {@code newBase}. */
    RebaseResult rebase(String runId, WorkspaceRef workspace, String newBase);
}
