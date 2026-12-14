package com.agenticsystemdesign.incidentinvestigationagent.temporal;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/** The two kinds of activity stub the workflows use. Call only from workflow code. */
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
