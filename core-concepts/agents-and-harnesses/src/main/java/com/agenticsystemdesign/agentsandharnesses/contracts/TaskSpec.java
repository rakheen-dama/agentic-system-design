package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/**
 * The input of one {@code AgentRunWorkflow}: everything the run is allowed, decided by code at intake. Nothing the
 * model reads can change it, and the workflow reads no config: what it needs is here.
 *
 * @param taskId       the submission's idempotency key; the workflow id is derived from it, so a duplicate
 *                     submission finds the run that already exists
 * @param issueId      the issue to fix or investigate (issues.yaml)
 * @param baseRevision the code-host revision the workspace starts from
 * @param maintainers  who may decide on this run's proposals, by name, as config named them at intake: the decision
 *                     validator checks the decider's name against this list, never a role the decision claims
 * @param eval         a suite run: the suite bot may approve it, nobody else's runs
 * @param suiteBot     the suite's approver, whose decision counts on an eval run only
 */
public record TaskSpec(String taskId, String issueId, Requester requester, Audience audience, ToolScope scope,
                       Limits limits, String baseRevision, List<String> maintainers, boolean eval, String suiteBot) {

    public TaskSpec {
        maintainers = maintainers == null ? List.of() : List.copyOf(maintainers);
    }
}
