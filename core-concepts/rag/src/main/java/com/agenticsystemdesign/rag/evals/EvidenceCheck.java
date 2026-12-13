package com.agenticsystemdesign.rag.evals;

import com.agenticsystemdesign.rag.retrieve.Passage;
import java.util.List;
import java.util.Locale;

/**
 * The lesson's way to read an eval: first ask whether the evidence reached the prompt, then whether the answer
 * used it. The two failures need different fixes (retrieval and context selection, or how the model uses context),
 * so they are told apart here, before anything is tuned. Pure: passages and text in, verdicts out.
 */
public final class EvidenceCheck {

    private EvidenceCheck() { }

    /** Which of the question's needs some passage in the prompt satisfies (same doc, phrase present). */
    public static List<Boolean> needsMet(EvalQuestion q, List<Passage> passages) {
        return q.needs().stream()
                .map(need -> passages.stream().anyMatch(p -> p.docId().equals(need.doc())
                        && normalise(p.text()).contains(normalise(need.phrase()))))
                .toList();
    }

    /** Docs that reached the prompt although this user may not read them. Any entry is a permission failure. */
    public static List<String> leaks(EvalQuestion q, List<Passage> passages) {
        return passages.stream().map(Passage::docId).filter(q.mustNotSee()::contains).distinct().toList();
    }

    /** The answer mentions every term it must (case-insensitive). */
    public static boolean answerMentionsAll(EvalQuestion q, String answer) {
        String a = normalise(answer);
        return q.answerMustMention().stream().allMatch(term -> a.contains(normalise(term)));
    }

    /** Where to look when an answer is wrong. */
    public static Verdict verdict(boolean allEvidenceInPrompt, boolean answerUsedIt) {
        if (!allEvidenceInPrompt) {
            return Verdict.RETRIEVAL_MISSED;
        }
        return answerUsedIt ? Verdict.PASS : Verdict.GENERATION_IGNORED;
    }

    static String normalise(String s) {
        return s.toLowerCase(Locale.ROOT).replace('`', ' ').replaceAll("\\s+", " ").trim();
    }

    public enum Verdict {
        /** The evidence reached the prompt and the answer used it. */
        PASS,
        /** The evidence never reached the prompt: fix search, ranking or the cutoff. */
        RETRIEVAL_MISSED,
        /** The evidence was in the prompt and the answer ignored it: fix the prompt or the model. */
        GENERATION_IGNORED
    }
}
