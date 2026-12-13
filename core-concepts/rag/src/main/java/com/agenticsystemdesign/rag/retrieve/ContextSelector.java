package com.agenticsystemdesign.rag.retrieve;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;

/**
 * Chooses what the model reads, walking the final ranking (after the rerank) from the top:
 * <ul>
 *   <li>the unit is the chunk's parent section when parents are expanded (a procedure arrives with its
 *       warnings), else the chunk itself;</li>
 *   <li>two chunks of one parent make one passage, not two copies of it: the second only adds its chunk id;</li>
 *   <li>at most {@code topK} passages: the cutoff comes after the rerank, so the reranker decides what makes it;</li>
 *   <li>a passage that doesn't fit what is left of the budget is skipped, and a smaller one further down may still
 *       fit. The prompt never exceeds the budget ({@link ContextSet} refuses a set that would).</li>
 * </ul>
 * Labels {@code S1, S2...} follow prompt order; the model cites them and the server resolves them.
 */
public final class ContextSelector {

    private final ToIntFunction<String> tokens;

    /** @param tokens the gateway's estimate, so the budget is counted the way the prompt will be */
    public ContextSelector(ToIntFunction<String> tokens) {
        this.tokens = tokens;
    }

    /**
     * @param ranked  every candidate, in final order
     * @param parents each candidate's parent text (needed only when parents are expanded)
     */
    public ContextSet select(List<Candidate> ranked, Map<ParentKey, ParentKey.Text> parents, SearchOptions options) {
        Map<Object, Draft> chosen = new LinkedHashMap<>();
        Set<Object> tooBig = new HashSet<>();
        List<Candidate> cut = new ArrayList<>();
        int used = 0;
        for (Candidate c : ranked) {
            Object unit = options.expandParents() ? ParentKey.of(c) : c.chunkId();
            Draft same = chosen.get(unit);
            if (same != null) {
                same.matched.add(c.chunkId());
                continue;
            }
            if (chosen.size() >= options.topK() || tooBig.contains(unit)) {
                cut.add(c);
                continue;
            }
            Draft draft = draft(c, parents, options.expandParents());
            if (used + draft.tokens > options.passageBudgetTokens()) {
                tooBig.add(unit);
                cut.add(c);
                continue;
            }
            chosen.put(unit, draft);
            used += draft.tokens;
        }
        List<Passage> passages = new ArrayList<>();
        for (Draft d : chosen.values()) {
            passages.add(d.toPassage("S" + (passages.size() + 1)));
        }
        return new ContextSet(passages, used, options.passageBudgetTokens(), ranked, cut);
    }

    private Draft draft(Candidate c, Map<ParentKey, ParentKey.Text> parents, boolean expand) {
        if (!expand) {
            return new Draft(c, c.heading(), c.text(), tokens.applyAsInt(c.text()));
        }
        ParentKey.Text parent = parents.get(ParentKey.of(c));
        if (parent == null) {
            // Every chunk has a parent in its build (a foreign key), read in the same snapshot as the chunk.
            throw new IllegalStateException("no parent text for " + ParentKey.of(c));
        }
        return new Draft(c, parent.heading(), parent.text(), tokens.applyAsInt(parent.text()));
    }

    /** A passage before its label is known; collects the ids of every chunk that led to it. */
    private static final class Draft {

        private final Candidate first;
        private final String heading;
        private final String text;
        private final int tokens;
        private final List<Long> matched = new ArrayList<>();

        Draft(Candidate first, String heading, String text, int tokens) {
            this.first = first;
            this.heading = heading;
            this.text = text;
            this.tokens = tokens;
            matched.add(first.chunkId());
        }

        Passage toPassage(String label) {
            return new Passage(label, first.docId(), first.revision(), first.buildId(), first.parentOrdinal(),
                    first.title(), heading, text, tokens, matched);
        }
    }
}
