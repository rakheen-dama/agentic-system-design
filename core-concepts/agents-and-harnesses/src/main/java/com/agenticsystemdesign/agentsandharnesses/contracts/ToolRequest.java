package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * Input of {@code ToolActivities.run}: run one call the workflow already checked against the scope.
 *
 * @param runId     the run the result is recorded for
 * @param seq       run-record seq of the result; a retried call finds it recorded and returns the same outcome
 * @param call      the model's call, arguments unparsed
 * @param scope     the run's scope, checked again by the activity (defence in depth, not the guarantee)
 * @param workspace what to materialise; an edit is recorded as {@code workspace.editCount()}
 */
public record ToolRequest(String runId, int seq, ToolCall call, ToolScope scope, WorkspaceRef workspace) {
}
