package com.agenticsystemdesign.multiagentcoordination.sheet;

import com.agenticsystemdesign.multiagentcoordination.mill.Party;

/**
 * Everything that Tamsin has written, and her form. {@link Sheet} makes each one once, and it is compared with {@code ==}:
 * an equal letter of another plan is another letter.
 */
public record Letter(int version, String text, Party party) {

    private static final String AGAIN = "\n\nThe customer writes again, later: ";

    Letter followedBy(String more, Party now) {
        return new Letter(version + 1, text + AGAIN + more, now);
    }

    /** What she wrote last. */
    public String lastMessage() {
        int again = text.lastIndexOf(AGAIN);
        return again < 0 ? text : text.substring(again + AGAIN.length());
    }
}
