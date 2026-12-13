package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * What a maintainer is asked to approve: one snapshot hash, on one base, to one destination.
 *
 * @param destination taken from the run's {@link ToolScope}, which took it from policy
 */
public record Proposal(String runId, String snapshotHash, String baseRevision, String destination, Verdict verdict) {
}
