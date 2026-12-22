package com.agenticsystemdesign.humanintheloop.card;

import com.agenticsystemdesign.humanintheloop.action.ActionType;
import com.agenticsystemdesign.humanintheloop.action.Order;
import com.agenticsystemdesign.humanintheloop.action.TheatreActions;
import com.agenticsystemdesign.humanintheloop.policy.Facts;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * What a person reads before they decide. Code writes it from the version's parameters and facts. What the agent, the
 * customer or a colleague wrote is put on one line and quoted, so that none of it can pass for a line of ours.
 */
public final class CardText {

    private CardText() { }

    public static String of(Proposal p, long expiresAt, Order order, String message) {
        ActionType action = TheatreActions.find(p.action()).orElseThrow();
        Map<String, String> params = p.params().entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> oneLine(e.getValue())));
        Facts facts = p.facts();
        List<String> lines = new ArrayList<>(action.describe().of(params, facts, order).lines().toList());
        lines.add((facts.reversible() ? "Can be undone. " : "Can't be undone. ") + facts.people()
                + (facts.people() == 1 ? " customer." : " customers."));
        lines.add("Asks a " + p.verdict().role() + " because: " + p.verdict().rule() + ".");
        if (p.version() > 1) {
            lines.add(p.madeBy().equals(Person.POLICY) ? "Asked again: the order has changed since the last version."
                    : "Changed by " + p.madeBy().name() + ".");
        }
        if (p.reason() != null) {
            lines.add("Staff say: " + quoted(p.reason()));
        }
        lines.add("The agent says (not checked): " + quoted(p.why()));
        lines.add("The customer wrote: " + quoted(message));
        lines.add((p.version() == Card.LAST_VERSION ? "Changed too often: approve or reject."
                : "You can change: " + String.join(", ", action.editable()) + ".")
                + " The agent will read your reason. No answer by " + Card.clock(expiresAt) + " means no.");
        return String.join("\n  ", lines);
    }

    private static String quoted(String text) {
        return '"' + oneLine(text) + '"';
    }

    private static String oneLine(String text) {
        return text.replaceAll("[\\p{C}\\p{Z}]+", " ").strip(); // control characters and every kind of space
    }
}
