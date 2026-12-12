/**
 * Approval and publish (component 9): a change is published at most once, and only if a maintainer approved that
 * exact content hash on that base. The model has no publish tool; the run snapshots the workspace
 * ({@link com.agenticsystemdesign.agentsandharnesses.publish.SnapshotStore}), proposes it, waits for a decision sent
 * as an Update ({@link com.agenticsystemdesign.agentsandharnesses.publish.ApprovalController}) and publishes through
 * the code host's compare-and-set ({@link com.agenticsystemdesign.agentsandharnesses.publish.LocalCodeHost}).
 */
package com.agenticsystemdesign.agentsandharnesses.publish;
