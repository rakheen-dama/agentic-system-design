package com.agenticsystemdesign.rag.retrieve;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.ToDoubleBiFunction;
import java.util.stream.Collectors;

/**
 * The reranker the tests use ({@code rag.reranker.provider=scripted}): deterministic and instant. By default a
 * candidate scores the share of the query's words found in its title, heading and text; a test can give it any
 * scoring it needs ({@link #scoreWith}), e.g. one shaped like the cross-encoder's measured judgement.
 */
public class ScriptedReranker implements Reranker {

    private static final Set<String> STOP_WORDS = Set.of("the", "and", "for", "with", "what", "how", "does", "did",
            "when", "who", "why", "where", "which", "this", "that", "are", "was", "you", "can", "should", "after");

    private volatile ToDoubleBiFunction<String, Candidate> scoring = ScriptedReranker::termOverlap;

    @Override
    public String id() {
        return "scripted";
    }

    @Override
    public List<Candidate> rerank(String query, List<Candidate> candidates) {
        ToDoubleBiFunction<String, Candidate> score = scoring;
        return candidates.stream().map(c -> c.withRerankScore(score.applyAsDouble(query, c)))
                .sorted(Comparator.comparingDouble(Candidate::rerankScore).reversed()) // stable: ties keep fused order
                .toList();
    }

    public void scoreWith(ToDoubleBiFunction<String, Candidate> scoring) {
        this.scoring = scoring;
    }

    public void reset() {
        this.scoring = ScriptedReranker::termOverlap;
    }

    /** The share of the query's words (stop words and short words left out) that the candidate contains. */
    static double termOverlap(String query, Candidate c) {
        Set<String> wanted = words(query);
        if (wanted.isEmpty()) {
            return 0;
        }
        Set<String> have = words(c.title() + " " + c.heading() + " " + c.text());
        return wanted.stream().filter(have::contains).count() / (double) wanted.size();
    }

    private static Set<String> words(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^a-z0-9_]+"))
                .filter(w -> w.length() > 2 && !STOP_WORDS.contains(w)).collect(Collectors.toSet());
    }
}
