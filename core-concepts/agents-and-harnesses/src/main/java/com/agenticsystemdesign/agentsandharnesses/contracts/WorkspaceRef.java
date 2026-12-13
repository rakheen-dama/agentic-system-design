package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * Names a workspace without holding it: the base revision plus the first {@code editCount} edits recorded for
 * {@code editsRunId}. Any worker materialises the identical tree from it.
 *
 * @param editsRunId   the run whose {@code workspace_edits} apply (a subagent reads its parent's)
 * @param baseRevision the code-host revision to start from
 * @param editCount    how many recorded edits to replay; also the edit_seq the next edit gets
 */
public record WorkspaceRef(String editsRunId, String baseRevision, int editCount) {
}
