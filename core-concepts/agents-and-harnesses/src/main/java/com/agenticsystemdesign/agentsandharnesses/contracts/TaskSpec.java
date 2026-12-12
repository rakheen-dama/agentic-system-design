package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * The input of one {@code AgentRunWorkflow}: everything the run is allowed, decided by code at intake. Nothing the
 * model reads can change it.
 *
 * @param taskId       the submission's idempotency key; the workflow id is derived from it, so a duplicate
 *                     submission finds the run that already exists
 * @param issueId      the issue to fix or investigate (issues.yaml)
 * @param baseRevision the code-host revision the workspace starts from
 * @param eval         a suite run: the suite bot may approve it, nobody else's runs
 */
public record TaskSpec(String taskId, String issueId, Requester requester, Audience audience, ToolScope scope,
                       Limits limits, String baseRevision, boolean eval) {
}
