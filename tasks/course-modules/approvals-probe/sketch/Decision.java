package com.agenticsystemdesign.approvals;

/** What a person said about one card. @param read the version of the order that they saw beside it */
public record Decision(String card, boolean yes, int read, String reason) {

    public Decision {
        if (yes != (reason == null || reason.isBlank())) { // "yes, but only £32" would pay £64
            throw new IllegalArgumentException("a no needs a reason, and a yes can't have one");
        }
    }
}
