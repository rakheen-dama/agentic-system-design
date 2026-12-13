package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * Input of the subagent's child workflow: a question, read-only tools, a slice of the parent's budget and time.
 *
 * @param parentRunId      whose workspace it reads and whose run pays for it
 * @param question         what the parent asked (the {@code investigate} call's argument)
 * @param workspace        the parent's workspace as it was when it asked (read-only)
 * @param scope            read-only tools, no destination
 * @param limits           its own limits: its turn cap, its budget slice as {@code budgetUsd}, the parent's remaining
 *                         active time as both deadlines, the parent's repeat and repair limits; {@code subagent} null
 * @param findingsMaxChars the longest findings text it may return
 */
public record InvestigateSpec(String parentRunId, String issueId, String question, WorkspaceRef workspace,
                              ToolScope scope, Limits limits, int findingsMaxChars) {
}
