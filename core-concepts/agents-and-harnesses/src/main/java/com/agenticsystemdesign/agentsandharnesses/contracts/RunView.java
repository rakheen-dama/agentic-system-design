package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * A run as its query shows it (read from workflow state, so it's there without a database).
 *
 * @param spendUsd        spend metered so far, as the run knows it (replies and failed tries; the outcome has the
 *                        trace's final figure)
 * @param reservedUsd     what the budget cap has counted so far
 * @param activeSeconds   active time used so far (excludes waiting for approval)
 * @param limits          the limits frozen at intake, or null before the run has read its input
 * @param pendingProposal the proposal waiting on a maintainer, or null
 * @param outcome         set once the run has ended, else null
 */
public record RunView(String runId, Phase phase, int turns, double spendUsd, double reservedUsd, int activeSeconds,
                      ToolScope scope, Limits limits, WorkspaceRef workspace, Proposal pendingProposal,
                      RunOutcome outcome) {

    public enum Phase { ADMITTING, RUNNING, VERIFYING, AWAITING_APPROVAL, PUBLISHING, FINISHED }
}
