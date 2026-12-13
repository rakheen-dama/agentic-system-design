package com.agenticsystemdesign.agentsandharnesses.publish;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChangeActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Proposal;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.RebaseResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.Snapshot;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import com.agenticsystemdesign.agentsandharnesses.tools.WorkspaceTrees;
import io.temporal.failure.ApplicationFailure;
import java.util.SortedMap;
import org.springframework.stereotype.Component;

/**
 * From a finished workspace to a published change. Every method is safe to retry: each write is keyed by something
 * the workflow chose (a content hash, run + hash, the idempotency key).
 *
 * <p><b>Guarantee:</b> what is published is exactly the approved bytes on exactly the approved base. {@link #publish}
 * reads the tree back by its hash and recomputes {@link SnapshotHash} from it and the proposal's base before it hands
 * anything to the code host, which then publishes at most once per key and only onto that base.
 */
@Component
public class ChangeActivitiesImpl implements ChangeActivities {

    private final SnapshotStore snapshots;
    private final Proposals proposals;
    private final CodeHost codeHost;
    private final WorkspaceTrees trees;

    public ChangeActivitiesImpl(SnapshotStore snapshots, Proposals proposals, CodeHost codeHost,
                                WorkspaceTrees trees) {
        this.snapshots = snapshots;
        this.proposals = proposals;
        this.codeHost = codeHost;
        this.trees = trees;
    }

    @Override
    public Snapshot snapshot(String runId, WorkspaceRef workspace) {
        return snapshots.freeze(runId, workspace);
    }

    @Override
    public void saveProposal(Proposal proposal) {
        proposals.save(proposal);
    }

    @Override
    public void recordDecision(Proposal proposal, Decision decision) {
        proposals.recordDecision(proposal, decision);
    }

    @Override
    public PublishResult publish(String idempotencyKey, Proposal proposal, String approvedBy) {
        SortedMap<String, String> files = snapshots.files(proposal.snapshotHash());
        if (!SnapshotHash.of(proposal.baseRevision(), files).equals(proposal.snapshotHash())) {
            throw ApplicationFailure.newNonRetryableFailure("snapshot " + proposal.snapshotHash()
                    + " is not a tree on base " + proposal.baseRevision(), "SnapshotMismatch");
        }
        String message = "Fix from agent run " + proposal.runId() + " (snapshot "
                + proposal.snapshotHash().substring(0, 8) + "), approved by " + approvedBy;
        PublishResult result = codeHost.publish(new PublishRequest(idempotencyKey, proposal.destination(),
                proposal.baseRevision(), files, message, approvedBy, proposal.snapshotHash()));
        if (result.kind() != PublishResult.Kind.BASE_MOVED) {
            proposals.markPublished(proposal, approvedBy);
        }
        return result;
    }

    /** The same edits on the new base: CLEAN with the new workspace, or CONFLICT naming the edit that no longer applies. */
    @Override
    public RebaseResult rebase(String runId, WorkspaceRef workspace, String newBase) {
        var rebased = new WorkspaceRef(workspace.editsRunId(), newBase, workspace.editCount());
        try {
            trees.tree(rebased);
            return new RebaseResult(RebaseResult.Kind.CLEAN, rebased, null);
        } catch (WorkspaceTrees.EditConflictException e) {
            return new RebaseResult(RebaseResult.Kind.CONFLICT, workspace, e.getMessage());
        }
    }
}
