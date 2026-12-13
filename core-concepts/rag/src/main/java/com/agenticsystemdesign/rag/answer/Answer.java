package com.agenticsystemdesign.rag.answer;

import java.util.List;

/**
 * What the user is shown, after the server checked it against the sources it put in the prompt.
 *
 * @param searchText       what search actually used (the rewrite of a follow-up, or the question)
 * @param text             the answer, with every label the server couldn't resolve taken out
 * @param citations        the sources the answer cites, each resolved by the server, never by the model
 * @param missing          what the sources didn't cover, as the model said it (empty when nothing)
 * @param droppedLabels    labels the model cited that weren't in its prompt (invented, or from another answer)
 * @param unverifiedQuotes evidence quotes that don't appear in the source they name
 */
public record Answer(String question, String searchText, String text, List<Citation> citations, String missing,
                     List<String> droppedLabels, List<String> unverifiedQuotes) {

    public Answer {
        citations = List.copyOf(citations);
        droppedLabels = List.copyOf(droppedLabels);
        unverifiedQuotes = List.copyOf(unverifiedQuotes);
        missing = missing == null ? "" : missing;
    }

    /** One cited source: enough to open the exact revision the answer was built from. */
    public record Citation(String label, String docId, long revision, String title, String heading) { }
}
