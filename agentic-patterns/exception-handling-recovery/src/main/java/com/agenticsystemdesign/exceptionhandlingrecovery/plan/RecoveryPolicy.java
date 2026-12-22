package com.agenticsystemdesign.exceptionhandlingrecovery.plan;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import java.time.Duration;

/**
 * What happens after each kind of failure: one treatment per class, forwards and backwards, and each has an end.
 * <pre>
 *   what came back           booking                             undoing
 *   no answer: busy, timed   the same key again, 4 tries in      the same key again, 6 tries in all, about a minute
 *   out, worker died         all; then the next supplier.        and a half at worst; then a person
 *                            The entry stays open, to be undone
 *   a no                     never asked again; the next         a person, at once: it has answered
 *                            supplier
 *   the model's fault        the gateway retries an outage;      can't happen: no model is involved
 *                            a lost worker: asked once more;
 *                            then the plan ends and is undone
 * </pre>
 * "It is busy" and "nobody knows whether it happened" are one class here. Asking again is safe for both, because the
 * key makes the supplier repeat its first answer; undoing is too, because a key can be cancelled before it was booked.
 *
 * <p>An attempt that timed out keeps running, and so does one that was called off: Temporal stops waiting, it doesn't
 * stop the request. Both may still land, and {@code SupplierBook} says what becomes of them.
 *
 * <p>There are no heartbeats: a worker that dies is noticed when its attempt times out, so after 10 seconds here, and
 * after 2 minutes if it died while the model was working.
 */
final class RecoveryPolicy {

    static final ActivityOptions BOOKING = supplierCall(4, Duration.ofSeconds(5));

    static final ActivityOptions UNDOING = supplierCall(6, Duration.ofSeconds(10));

    /** Once: the workflow asks again by itself, so that every attempt is paid for out of {@link Spend}. */
    static final ActivityOptions READING = ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofMinutes(2))
            .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(1).build())
            .build();

    private RecoveryPolicy() { }

    private static ActivityOptions supplierCall(int tries, Duration longestWait) {
        return ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofSeconds(10))
                .setRetryOptions(RetryOptions.newBuilder()
                        .setInitialInterval(Duration.ofSeconds(1))
                        .setBackoffCoefficient(2)
                        .setMaximumInterval(longestWait)
                        .setMaximumAttempts(tries)
                        .build())
                .build();
    }
}
