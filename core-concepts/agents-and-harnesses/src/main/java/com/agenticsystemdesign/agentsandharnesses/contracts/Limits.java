package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * Everything that bounds one run, frozen at intake and carried in its input, so the workflow reads no config: a
 * config change made while a run waits a week can't change what the run does, or make its replay diverge.
 * Deadlines count active time only: time spent waiting for a maintainer doesn't use them up.
 *
 * @param maxTurns               model turns the loop may take
 * @param softDeadlineSeconds    active time after which the harness asks the model to wrap up
 * @param hardDeadlineSeconds    active time after which the harness cancels the in-flight call and stops the run
 * @param budgetUsd              spend cap for the run, subagents and failed attempts included
 * @param repeatNudgeAt          the same tool + arguments + result this many times: a note asks the model to change
 *                               course
 * @param repeatStopAt           ...this many times: the run stops
 * @param repairLimit            failed tool calls in a row (garbled, unknown, refused) before the run stops as
 *                               INCOMPLETE
 * @param replyTokens            output tokens each model call reserves (its {@code max_tokens})
 * @param maxParallelTools       read-only calls of one turn that run as parallel activities at once
 * @param approvalTimeoutSeconds how long a proposal waits for a maintainer before the run ends APPROVAL_EXPIRED
 * @param subagent               the limits of a subagent this run starts, or null when it may start none (a
 *                               subagent's own limits)
 */
public record Limits(int maxTurns, int softDeadlineSeconds, int hardDeadlineSeconds, double budgetUsd,
                     int repeatNudgeAt, int repeatStopAt, int repairLimit, int replyTokens, int maxParallelTools,
                     long approvalTimeoutSeconds, Subagent subagent) {

    /**
     * What a run gives each subagent it starts.
     *
     * @param maxTurns         the subagent's turn cap
     * @param budgetShare      share of the parent's remaining budget the subagent may spend (its slice)
     * @param findingsMaxChars the longest findings it may return
     */
    public record Subagent(int maxTurns, double budgetShare, int findingsMaxChars) {
    }
}
