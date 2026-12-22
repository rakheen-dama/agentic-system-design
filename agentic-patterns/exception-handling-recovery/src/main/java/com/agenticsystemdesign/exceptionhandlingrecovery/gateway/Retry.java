package com.agenticsystemdesign.exceptionhandlingrecovery.gateway;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/** How often a failed call may be sent in all, and how long to wait in between. */
public record Retry(int maxAttempts, Duration baseDelay, Duration maxDelay) {

    public Retry {
        if (maxAttempts < 1 || baseDelay == null || baseDelay.isNegative()
                || maxDelay == null || maxDelay.isNegative()) {
            throw new IllegalArgumentException("maxAttempts must be at least 1 and both delays 0 or more, not "
                    + maxAttempts + ", " + baseDelay + " and " + maxDelay);
        }
    }

    /** Doubles with every attempt, up to the maximum. Half is random, so callers that failed together spread out. */
    Duration delayAfter(int attempt) {
        double doubled = baseDelay.toMillis() * Math.pow(2, attempt - 1);
        long half = (long) Math.min(doubled, maxDelay.toMillis()) / 2;
        return Duration.ofMillis(half + ThreadLocalRandom.current().nextLong(half + 1));
    }
}
