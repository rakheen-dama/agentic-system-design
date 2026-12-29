package com.agenticsystemdesign.codeexecution.tools;

import java.util.List;

/**
 * What came through the door in one run, counted by us.
 *
 * @param deliveries how many different ones were read; the same week read four times is still one week
 * @param refusals   our reasons, in the order in which they were given
 */
public record Reads(int calls, int deliveries, int customers, List<String> refusals) {

    public static final Reads NONE = new Reads(0, 0, 0, List.of());

    public Reads {
        refusals = List.copyOf(refusals);
    }
}
