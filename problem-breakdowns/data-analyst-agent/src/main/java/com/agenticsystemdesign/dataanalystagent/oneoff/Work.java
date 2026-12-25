package com.agenticsystemdesign.dataanalystagent.oneoff;

/**
 * What it may cost to check one plan: steps visited and tables listed, together. A short query can double either with
 * every line. A plan as people need it takes less than a tenth of this, and so deep a walk still fits a thread's stack.
 */
final class Work {

    static class UsedUp extends RuntimeException { }

    private int left = 2_000;

    /** Before the work is done. */
    void spend(int units) {
        left -= units;
        if (left < 0) {
            throw new UsedUp();
        }
    }
}
