package com.agenticsystemdesign.quarantinedreader.desk;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** The questions to Orla. Each is answered once, with "no" or with the value that stands on it. */
final class Cards {

    /** A card that Orla has said yes to. Only {@link #answer} makes one, and once for each card. */
    static final class Used {
        final Card card;

        private Used(Card card) {
            this.card = card;
        }
    }

    private final Map<String, Card> cards = new HashMap<>();
    private final Map<String, String> answers = new HashMap<>();

    synchronized void add(Card card) {
        cards.put(card.id(), card);
    }

    synchronized Card find(String id) {
        return Optional.ofNullable(cards.get(id)).orElseThrow(() -> NotDone.unknown("card " + id));
    }

    /** @return empty for a no. Any other text than the two answers leaves the card open. */
    synchronized Optional<Used> answer(Card card, String answer) {
        boolean yes = card.yes().equals(answer);
        if (!yes && !"no".equals(answer)) {
            throw new NotDone(NotDone.Kind.NOT_AN_ANSWER, "answer \"%s\" or \"no\"".formatted(card.yes()));
        }
        if (answers.putIfAbsent(card.id(), answer) != null) {
            throw new NotDone(NotDone.Kind.TOO_LATE, "this card has its answer already: " + answers.get(card.id()));
        }
        return yes ? Optional.of(new Used(card)) : Optional.empty();
    }
}
