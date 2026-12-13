package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.contracts.FailureTypes;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskQueues;
import com.agenticsystemdesign.agentsandharnesses.contracts.VerifyActivities;
import io.temporal.activity.ActivityCancellationType;
import io.temporal.activity.ActivityOptions;
import io.temporal.api.enums.v1.ParentClosePolicy;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.ChildWorkflowCancellationType;
import io.temporal.workflow.ChildWorkflowOptions;
import java.time.Duration;

/**
 * Every timeout, retry policy and task queue the run's workflows use, in one place. Each one says what happens when
 * the thing behind it is slow, flaky or gone, so the history shows retries (an attempt number), never a lost step.
 */
final class ActivityPolicies {

    private ActivityPolicies() {
    }

    /** Attempts the workflow makes at one model turn before the run stops as MODEL_FAILED. */
    static final int MODEL_ATTEMPTS = 3;

    /**
     * Model calls, on the rate-limited queue: one try of the activity per attempt, because the workflow makes the
     * attempts ({@link #MODEL_ATTEMPTS}, {@link #modelRetryDelay}), each with what is left of the budget after the
     * ones before it were charged. A dead worker is noticed by the missing heartbeat within 10 s; its attempt is
     * charged the reservation it heartbeated. A cancelled call (hard deadline) is waited for until it has really
     * stopped, so nothing it spends lands after the run ended.
     */
    static ActivityOptions model() {
        return ActivityOptions.newBuilder()
                .setTaskQueue(TaskQueues.MODEL_CALLS)
                .setStartToCloseTimeout(Duration.ofMinutes(6))     // agent.response-timeout (5m) and some
                .setHeartbeatTimeout(Duration.ofSeconds(10))
                .setCancellationType(ActivityCancellationType.WAIT_CANCELLATION_COMPLETED)
                .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(1).build())
                .build();
    }

    /** The pause before the workflow's next attempt at a model turn: 2 s, doubling, at most 30 s. */
    static Duration modelRetryDelay(int failedAttempts) {
        return Duration.ofSeconds(Math.min(30, 2L << Math.min(failedAttempts - 1, 4)));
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
     * Snapshot, proposal, decision, rebase. Each is idempotent (by content hash or by run + hash), so they may be
     * retried. A harness bug (a snapshot or revision that doesn't exist, a tree that can't be rebuilt, a path that
     * isn't plain) comes back typed and non-retryable ({@link FailureTypes#HARNESS_BUG}): it would fail the same way
     * on every attempt.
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
                        .setDoNotRetry(FailureTypes.HARNESS_BUG, FailureTypes.SNAPSHOT_MISMATCH)
                        .build())
                .build();
    }

    /**
     * Publishing an approved change: retried without limit, at most a minute apart, until the code host answers.
     * A maintainer approved it, so the run never gives up on it while the code host is down; the key
     * {@code runId:hash} makes every retry safe (a publish that committed and then crashed finds its own
     * publication). Only a harness bug or a snapshot that no longer matches its hash ends it.
     */
    static ActivityOptions publish() {
        return ActivityOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS)
                .setStartToCloseTimeout(Duration.ofMinutes(1))
                .setRetryOptions(RetryOptions.newBuilder()
                        .setInitialInterval(Duration.ofSeconds(1))
                        .setBackoffCoefficient(2)
                        .setMaximumInterval(Duration.ofMinutes(1))
                        .setDoNotRetry(FailureTypes.HARNESS_BUG, FailureTypes.SNAPSHOT_MISMATCH)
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

    /**
     * Giving the slot back as the run ends: a few attempts (about a minute at most), then the run goes on to save its
     * outcome without it. Giving up can't hold the slot for longer than it would be held anyway: the slot row expires
     * at the run's execution deadline. (Not {@link #admission()}: its unlimited attempts would keep the outcome
     * unsaved until that deadline.)
     */
    static ActivityOptions slotRelease() {
        return ActivityOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS)
                .setStartToCloseTimeout(Duration.ofSeconds(10))
                .setRetryOptions(RetryOptions.newBuilder()
                        .setInitialInterval(Duration.ofSeconds(1))
                        .setBackoffCoefficient(2)
                        .setMaximumInterval(Duration.ofSeconds(5))
                        .setMaximumAttempts(5)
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
     * The subagent, a child workflow with a deterministic id. It is terminated if its parent closes. A cancelled
     * parent (hard deadline, cancelled run) waits until the child's cancellation completes: the child's own model
     * call in flight has stopped and logged its try by then, so the outcome the parent saves next meters it too.
     */
    static ChildWorkflowOptions subagent(String workflowId) {
        return ChildWorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS)
                .setWorkflowId(workflowId)
                .setParentClosePolicy(ParentClosePolicy.PARENT_CLOSE_POLICY_TERMINATE)
                .setCancellationType(ChildWorkflowCancellationType.WAIT_CANCELLATION_COMPLETED)
                .build();
    }
}
