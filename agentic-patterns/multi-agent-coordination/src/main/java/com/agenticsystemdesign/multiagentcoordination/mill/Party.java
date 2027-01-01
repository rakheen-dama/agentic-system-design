package com.agenticsystemdesign.multiagentcoordination.mill;

/** What Tamsin's form says: full hours and pounds. Code can check all of it, and a party that can't be isn't made. */
public record Party(int guests, int opens, int ends, int budget) {

    public Party {
        if (guests < 1 || budget < 0 || opens < 10 || ends > 23 || ends <= opens || ends - opens > 10) {
            throw new IllegalArgumentException("a party has guests, a budget, and lasts one to ten hours between 10 and 23");
        }
    }
}
