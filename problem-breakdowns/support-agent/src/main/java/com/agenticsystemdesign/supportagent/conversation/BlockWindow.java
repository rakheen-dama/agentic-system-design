package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.EventType;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Where to cut the verbatim history when it grows too long. Pure.
 *
 * <p>The window advances in blocks: history grows until it passes {@code compactAt} (estimated tokens), then the oldest
 * block is folded into the state record so that about {@code trimTo} stays verbatim. The gap between the two is the
 * hysteresis that lets the cached prefix survive many turns (compacting every turn would rewrite it every turn: a
 * finding of context-engineering).
 *
 * <p>Guarantee: a cut lands only before a customer message that arrived while no turn was running, with every tool
 * request before it answered. So whole exchanges are folded, a tool call is never separated from its result, and the
 * message the current turn is answering always stays verbatim.
 */
public final class BlockWindow {

    private BlockWindow() {
    }

    /**
     * One event of the history, as the window sees it.
     *
     * @param requested keys of the tool calls it asks for (a {@code tool.request})
     * @param answered  keys of the tool calls it answers (a {@code tool.result})
     * @param tokens    its estimated size in the prompt
     */
    public record Entry(long seq, EventType type, List<String> requested, List<String> answered, int tokens) { }

    /** Fold every event up to and including {@code throughSeq}. */
    public record Cut(long throughSeq, int folded, int tokensKept) { }

    public static Optional<Cut> plan(List<Entry> history, int compactAt, int trimTo) {
        int total = history.stream().mapToInt(Entry::tokens).sum();
        if (total <= compactAt) {
            return Optional.empty();
        }
        Set<String> unanswered = new HashSet<>();
        boolean inTurn = false;
        int before = 0; // tokens before index i
        Cut last = null;
        for (int i = 0; i < history.size(); i++) {
            Entry e = history.get(i);
            boolean exchangeStarts = e.type() == EventType.CUSTOMER_MESSAGE && !inTurn && unanswered.isEmpty();
            if (i > 0 && exchangeStarts) {
                last = new Cut(history.get(i - 1).seq(), i, total - before);
                if (last.tokensKept() <= trimTo) {
                    return Optional.of(last); // the oldest cut that brings the history down to size
                }
            }
            unanswered.addAll(e.requested());
            unanswered.removeAll(e.answered());
            switch (e.type()) {
                case AGENT_MESSAGE, TOOL_REQUEST -> inTurn = true;
                case TURN_ENDED -> inTurn = false;
                default -> { }
            }
            before += e.tokens();
        }
        return Optional.ofNullable(last); // still above trimTo: fold as much as can be folded safely
    }
}
