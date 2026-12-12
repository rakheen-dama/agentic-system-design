package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * Input of the subagent's child workflow: a question, read-only tools, a slice of the parent's budget and time.
 *
 * @param parentRunId      charged for the subagent's spend
 * @param question         what the parent asked (the {@code investigate} call's argument)
 * @param workspace        the parent's workspace as it was when it asked (read-only)
 * @param scope            read-only tools, no destination
 * @param maxTurns         the subagent's turn cap
 * @param budgetUsd        its slice of the parent's remaining budget
 * @param timeLimitSeconds within the parent's remaining active time
 * @param findingsMaxChars the longest findings text it may return
 */
public record InvestigateSpec(String parentRunId, String issueId, String question, WorkspaceRef workspace,
                              ToolScope scope, int maxTurns, double budgetUsd, int timeLimitSeconds,
                              int findingsMaxChars) {
}
