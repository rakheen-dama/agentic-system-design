package com.agenticsystemdesign.rag.retrieve;

import java.util.List;
import java.util.Optional;

/**
 * What one question's retrieval produced: the passages for the prompt, and the ranking they were chosen from.
 *
 * @param tokens  the passages' total size; never more than {@code budgetTokens}
 * @param ranked  every candidate in final order (after fusion and, if on, the rerank)
 * @param cut     candidates left out by the cutoff or the budget
 */
public record ContextSet(List<Passage> passages, int tokens, int budgetTokens, List<Candidate> ranked,
                         List<Candidate> cut) {

    public ContextSet {
        passages = List.copyOf(passages);
        ranked = List.copyOf(ranked);
        cut = List.copyOf(cut);
        if (tokens > budgetTokens) {
            throw new IllegalStateException("passages take " + tokens + " tokens, over the budget of " + budgetTokens);
        }
    }

    public Optional<Passage> byLabel(String label) {
        return passages.stream().filter(p -> p.label().equals(label)).findFirst();
    }

    public static ContextSet empty(int budgetTokens) {
        return new ContextSet(List.of(), 0, budgetTokens, List.of(), List.of());
    }
}
