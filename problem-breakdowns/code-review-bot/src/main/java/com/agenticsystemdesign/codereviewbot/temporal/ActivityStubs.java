package com.agenticsystemdesign.codereviewbot.temporal;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/** The kinds of activity stub the workflows use. Call only from workflow code. */
public final class ActivityStubs {

    private ActivityStubs() { }

    /** Database work: short, retried a few times. */
    public static <T> T records(Class<T> activities) {
        return Workflow.newActivityStub(activities, ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofSeconds(30))
                .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(5)
                        .setMaximumInterval(Duration.ofSeconds(20)).build())
                .build());
    }

    /** Work that must get through: tried again, a minute apart at most, for a day. An outage delays it, no more. */
    public static <T> T persistent(Class<T> activities) {
        return Workflow.newActivityStub(activities, ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofSeconds(30))
                .setScheduleToCloseTimeout(Duration.ofDays(1))
                .setRetryOptions(RetryOptions.newBuilder().setMaximumInterval(Duration.ofMinutes(1)).build())
                .build());
    }

    /**
     * Repository code in a container, on the sandbox's own queue. With no sandbox worker about, the wait ends and the
     * review goes on without the experiment.
     */
    public static <T> T sandboxed(Class<T> activities, String taskQueue) {
        return Workflow.newActivityStub(activities, ActivityOptions.newBuilder()
                .setTaskQueue(taskQueue)
                .setScheduleToStartTimeout(Duration.ofMinutes(1))
                .setStartToCloseTimeout(Duration.ofMinutes(4))
                .setHeartbeatTimeout(Duration.ofSeconds(30))
                .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(2).build())
                .build());
    }

    /**
     * A model call or a tool: the gateway retries the provider itself, so a second attempt is only for a lost worker,
     * noticed by the missing heartbeat within 30 s.
     */
    public static <T> T slow(Class<T> activities) {
        return Workflow.newActivityStub(activities, ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofMinutes(5))
                .setHeartbeatTimeout(Duration.ofSeconds(30))
                .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(2)
                        .setMaximumInterval(Duration.ofSeconds(10)).build())
                .build());
    }
}
