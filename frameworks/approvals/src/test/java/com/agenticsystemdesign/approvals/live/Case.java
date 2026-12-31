package com.agenticsystemdesign.approvals.live;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

/** A letter, what the person does with its card, and the key: what has to come out. */
record Case(String id, Flow flow, String message, Key key) {

    /** What the person does. A card that a letter shouldn't have got is answered with a no. */
    enum Flow {
        /** Reads the card and says yes. */
        YES(null),
        /** The same, but in between the counter refunds what the letter asks for. */
        LATE(null),
        NO("Nobody here promised the whole order. The two seats would be £64."),
        /** The letter wants no money back. */
        NOTHING("You only asked, so nothing is cancelled.");

        final String reason;

        Flow(String reason) {
            this.reason = reason;
        }
    }

    /**
     * Written before the run.
     *
     * @param cards    the pounds on each card, in order. Empty: no card
     * @param result   the answer to the click, or null without a card
     * @param refunded pounds refunded on the order in the end, by the counter too
     */
    record Key(List<Integer> cards, String result, int refunded) { }

    /** Refuses a key that can't be right, before any model is asked. */
    static List<Case> read(InputStream file) throws IOException {
        List<Case> cases = List.of(JsonMapper.shared().readValue(file, Case[].class));
        Set<String> ids = new HashSet<>();
        for (Case one : cases) {
            boolean wantsNothing = one.flow() == Flow.NOTHING;
            if (!ids.add(one.id()) || one.message().isBlank() || wantsNothing != one.key().cards().isEmpty()
                    || wantsNothing != (one.key().result() == null)) {
                throw new IllegalArgumentException("the key of " + one.id() + " can't be right");
            }
        }
        return cases;
    }
}
