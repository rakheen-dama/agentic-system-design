package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.contracts.TaskQueues;
import com.agenticsystemdesign.agentsandharnesses.contracts.VerifyActivities;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway;
import io.temporal.activity.ActivityCancellationType;
import io.temporal.activity.ActivityOptions;
import io.temporal.api.enums.v1.ParentClosePolicy;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.ChildWorkflowCancellationType;
import io.temporal.workflow.ChildWorkflowOptions;
import java.time.Duration;
import java.util.NoSuchElementException;

/**
 * Every timeout, retry policy and task queue the run's workflows use, in one place. Each one says what happens when
 * the thing behind it is slow, flaky or gone, so the history shows retries (an attempt number), never a lost step.
 */
final class ActivityPolicies {

    private ActivityPolicies() {
    }

    /**
     * Model calls, on the rate-limited queue. A dead worker is noticed by the missing heartbeat within 10 s and the
     * call is retried elsewhere; the gateway charges earlier attempts of the same seq at worst case, so retries
     * never spend past the allowance. Running out of budget is final. A cancelled call (hard deadline) is waited
     * for until it has really stopped, so nothing it spends lands after the run ended.
     */
    static ActivityOptions model() {
        return ActivityOptions.newBuilder()
                .setTaskQueue(TaskQueues.MODEL_CALLS)
                .setStartToCloseTimeout(Duration.ofMinutes(6))     // agent.response-timeout (5m) and some
                .setHeartbeatTimeout(Duration.ofSeconds(10))
                .setCancellationType(ActivityCancellationType.WAIT_CANCELLATION_COMPLETED)
                .setRetryOptions(RetryOptions.newBuilder()
                        .setInitialInterval(Duration.ofSeconds(2))
                        .setBackoffCoefficient(2)
                        .setMaximumInterval(Duration.ofSeconds(30))
                        .setMaximumAttempts(3)
                        .setDoNotRetry(ModelGateway.BUDGET_EXHAUSTED)
                        .build())
                .build();
    }

    /**
     * Tool calls. A mistake the model can fix comes back as a result, so only transient failures (code host down,
     * sandbox down) reach this policy: retried with backoff, five attempts in about 15 s, then answered to the model
     * as a failed call (an ERROR result). A sandbox that stays down doesn't end the run here: the model can still
     * read and edit, the verifier needs the sandbox too and says UNVERIFIED (never DONE), and the repair limit and
     * the turn cap stop a model that keeps calling. Every tool heartbeats, so a dead worker is noticed in 10 s.
     */
    static ActivityOptions tools() {
        return ActivityOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS)
                .setStartToCloseTimeout(Duration.ofMinutes(2))     // the sandbox's own limit is 60 s
                .setHeartbeatTimeout(Duration.ofSeconds(10))
                .setRetryOptions(RetryOptions.newBuilder()
                        .setInitialInterval(Duration.ofSeconds(1))
                        .setBackoffCoefficient(2)
                        .setMaximumInterval(Duration.ofSeconds(20))
                        .setMaximumAttempts(5)
                        .build())
                .build();
    }

    /**
     * The verifier, on its own queue and worker. Its start-to-close comes from its worst case
     * ({@link VerifyActivities#START_TO_CLOSE_SECONDS}); it heartbeats, so a dead worker is noticed in 10 s. A sandbox
     * that is down gives UNVERIFIED at once (no retry), and a verify that fails for good is UNVERIFIED too: never a
     * pass.
     */
    static ActivityOptions verify() {
        return ActivityOptions.newBuilder()
                .setTaskQueue(TaskQueues.VERIFICATION)
                .setStartToCloseTimeout(Duration.ofSeconds(VerifyActivities.START_TO_CLOSE_SECONDS))
                .setHeartbeatTimeout(Duration.ofSeconds(10))
                .setRetryOptions(RetryOptions.newBuilder()
                        .setInitialInterval(Duration.ofSeconds(2))
                        .setMaximumInterval(Duration.ofSeconds(30))
                        .setMaximumAttempts(3)
                        .build())
                .build();
    }

    /**
     * Snapshot, proposal, publish, rebase. Each is idempotent (by content hash or by the publish key
     * {@code runId:hash}), so they may be retried many times: a publish that committed and then crashed finds its
     * own publication on the next attempt. A harness bug (a snapshot or revision that doesn't exist, a tree that
     * can't be rebuilt, a path that isn't plain) fails the same way on every attempt, so it is not retried.
     */
    static ActivityOptions changes() {
        return ActivityOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS)
                .setStartToCloseTimeout(Duration.ofMinutes(1))
                .setRetryOptions(RetryOptions.newBuilder()
                        .setInitialInterval(Duration.ofSeconds(1))
                        .setBackoffCoefficient(2)
                        .setMaximumInterval(Duration.ofSeconds(30))
                        .setMaximumAttempts(10)
                        .setDoNotRetry(NoSuchElementException.class.getName(), IllegalStateException.class.getName(),
                                IllegalArgumentException.class.getName())
                        .build())
                .build();
    }

    /**
     * Admission: a run waits for a slot by retrying, with no attempt limit, so the wait shows in its history as
     * the attempt count. Cancelling a waiting run waits for an attempt in flight to end, so the slot it may have
     * taken is released by the cleanup that follows.
     */
    static ActivityOptions admission() {
        return ActivityOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS)
                .setStartToCloseTimeout(Duration.ofSeconds(10))
                .setCancellationType(ActivityCancellationType.WAIT_CANCELLATION_COMPLETED)
                .setRetryOptions(RetryOptions.newBuilder()
                        .setInitialInterval(Duration.ofSeconds(1))
                        .setBackoffCoefficient(1.5)
                        .setMaximumInterval(Duration.ofSeconds(15))
                        .build())
                .build();
    }

    /** The run record's first and last entries. Idempotent per run, retried until the database answers. */
    static ActivityOptions records() {
        return ActivityOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS)
                .setStartToCloseTimeout(Duration.ofSeconds(10))
                .setRetryOptions(RetryOptions.newBuilder()
                        .setInitialInterval(Duration.ofSeconds(1))
                        .setMaximumInterval(Duration.ofSeconds(30))
                        .build())
                .build();
    }

    /**
     * The subagent, a child workflow with a deterministic id. It is terminated if its parent closes, and a
     * cancelled parent doesn't wait for it: the child's findings are worthless to a run that stopped.
     */
    static ChildWorkflowOptions subagent(String workflowId) {
        return ChildWorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS)
                .setWorkflowId(workflowId)
                .setParentClosePolicy(ParentClosePolicy.PARENT_CLOSE_POLICY_TERMINATE)
                .setCancellationType(ChildWorkflowCancellationType.TRY_CANCEL)
                .build();
    }
}
