package com.agenticsystemdesign.agentsandharnesses.contracts;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.UpdateValidatorMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * One agent run, owned by the workflow engine: the loop, its limits and deadline timers, verification, the wait
 * for a maintainer and publishing. Its state is its event history, so the run carries on whatever process dies, and
 * a run waiting for approval holds no worker. Runs on the {@link TaskQueues#AGENT_RUNS} queue; the workflow id is
 * derived from {@link TaskSpec#taskId()}.
 */
@WorkflowInterface
public interface AgentRunWorkflow {

    @WorkflowMethod
    RunOutcome run(TaskSpec spec);

    /**
     * A maintainer's decision on the pending proposal. Returns what happens next ("publishing", "rejected").
     * Only called once {@link #validateDecide} accepted the decision.
     */
    @UpdateMethod
    String decide(Decision decision);

    /**
     * Refuses (by throwing) a decision for any hash but the pending one, from anyone the run's frozen maintainer list
     * doesn't name (the suite bot, on an eval run only), or when no proposal is pending. A refused Update is never
     * written to history. Must not change state.
     */
    @UpdateValidatorMethod(updateName = "decide")
    void validateDecide(Decision decision);

    @QueryMethod
    RunView view();
}
