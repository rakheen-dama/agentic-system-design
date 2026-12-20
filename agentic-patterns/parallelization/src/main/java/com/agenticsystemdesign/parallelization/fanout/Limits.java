package com.agenticsystemdesign.parallelization.fanout;

import java.time.Duration;

/**
 * What one fan-out may use.
 *
 * @param slots  how many branches may work at the same time
 * @param branch how long one branch may work, counted from when it gets a slot
 * @param group  how long the whole fan-out may take, waiting for slots included
 */
public record Limits(int slots, Duration branch, Duration group) {

    public Limits {
        if (slots <= 0) {
            throw new IllegalArgumentException("slots must be above 0, not " + slots);
        }
        requirePositive("branch deadline", branch);
        requirePositive("group deadline", group);
    }

    public Limits withSlots(int slots) {
        return new Limits(slots, branch, group);
    }

    private static void requirePositive(String name, Duration deadline) {
        if (!deadline.isPositive()) {
            throw new IllegalArgumentException("the " + name + " must be above 0, not " + deadline);
        }
    }
}
