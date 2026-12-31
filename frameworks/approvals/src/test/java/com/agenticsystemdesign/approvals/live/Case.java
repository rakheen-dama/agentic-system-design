package com.agenticsystemdesign.approvals.live;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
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
     * Written before the run, by somebody who has the letter. {@link #read} checks it.
     *
     * @param cards    the pounds on each card, in order. Empty: no card
     * @param result   the answer to the click, or null without a card
     * @param refunded pounds refunded on the order in the end, by the counter too
     */
    record Key(List<Integer> cards, String result, int refunded) { }

    /** Refuses what can't be right, before any model is asked: a wrong key would hide a difference between the sides. */
    static List<Case> read(InputStream file) throws IOException {
        List<Case> cases = List.of(JsonMapper.shared().readValue(file, Case[].class));
        Set<String> ids = new HashSet<>();
        for (Case one : cases) {
            if (one.id() == null || !ids.add(one.id())) {
                throw new IllegalArgumentException("the id " + one.id() + " is missing or there twice");
            }
            if (one.message() == null || one.message().isBlank() || one.message().length() > 1_000) {
                throw new IllegalArgumentException("the app would refuse the message of " + one.id());
            }
            if (one.key() == null || !one.key().equals(one.onlyRightKey())) {
                throw new IllegalArgumentException("the key of %s can't be right: with this flow and card it is %s"
                        .formatted(one.id(), one.onlyRightKey()));
            }
        }
        return cases;
    }

    /** The letter decides the flow and the card. The rest follows. Null: no letter can have this flow and card. */
    private Key onlyRightKey() {
        if (flow == Flow.NOTHING) {
            return new Key(List.of(), null, 0);
        }
        // Six seats at £32 each, and one card for a letter.
        if (flow == null || key == null || key.cards() == null || IntStream.rangeClosed(1, 6)
                .noneMatch(seats -> List.of(32 * seats).equals(key.cards()))) {
            return null;
        }
        int pounds = key.cards().getFirst();
        return switch (flow) {
            case YES -> new Key(key.cards(), "£" + pounds + " was refunded.", pounds);
            case LATE -> new Key(key.cards(), "Nothing was refunded now: the order has changed since a colleague "
                    + "looked at it. Refunded so far: £" + pounds + ".", pounds);
            default -> new Key(key.cards(), "Nothing was refunded now: " + flow.reason, 0);
        };
    }
}
