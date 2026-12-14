package com.agenticsystemdesign.supportagent.conversation;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import java.time.Duration;

/**
 * How long each kind of case activity may take and how it is retried. Every activity is safe to retry (see
 * {@link CaseActivities}), so retries are about outages, not about correctness. Bad input
 * (IllegalArgumentException, IllegalStateException) and refusals ({@code Refused}) are never retried.
 */
final class ActivityPolicies {

    private static final String[] NOT_RETRYABLE = {
            IllegalArgumentException.class.getName(), IllegalStateException.class.getName(), "Refused"};

    private ActivityPolicies() {
    }

    /** Database work (events, owner, evidence, confirmations): quick; five attempts over about half a minute. */
    static ActivityOptions records() {
        return options(Duration.ofSeconds(30), 5, Duration.ofSeconds(1), Duration.ofSeconds(20));
    }

    /**
     * A model call (router, compaction, agent step) or a tool that may call one (check_refund can ask the judge). The
     * gateway retries the provider itself (3 attempts, up to 3 minutes each), so the activity's limit covers that, and
     * a second attempt is only for a lost worker; a saved step is never re-asked.
     */
    static ActivityOptions modelCalls() {
        return options(Duration.ofMinutes(10), 2, Duration.ofSeconds(2), Duration.ofSeconds(10));
    }

    /**
     * Submitting a refund, or asking about a PENDING one. Commerce outages are expected (a lost response is retried
     * with the same idempotency key, the action id, so it can't refund twice): six attempts, 1 s doubling to 30 s,
     * covers about a minute of outage before the workflow gives up and hands the case to a person.
     */
    static ActivityOptions money() {
        return options(Duration.ofSeconds(30), 6, Duration.ofSeconds(1), Duration.ofSeconds(30));
    }

    private static ActivityOptions options(Duration timeout, int attempts, Duration initial, Duration max) {
        return ActivityOptions.newBuilder()
                .setStartToCloseTimeout(timeout)
                .setRetryOptions(RetryOptions.newBuilder()
                        .setInitialInterval(initial)
                        .setBackoffCoefficient(2)
                        .setMaximumInterval(max)
                        .setMaximumAttempts(attempts)
                        .setDoNotRetry(NOT_RETRYABLE)
                        .build())
                .build();
    }
}
