package com.agenticsystemdesign.deepresearchagent.reader;

import com.agenticsystemdesign.deepresearchagent.sources.Found;
import java.util.List;

/**
 * What the reader filled in about a page that answers. It points at sentences by their numbers and quotes
 * none.
 *
 * @param answer a number of percent that code read in the sentence, {@link Percent#OPEN}, YES or NO
 * @param says   the sentence that answers
 * @param how    at most two sentences that tell how it was found out; may be empty
 * @param paid   the sentence about who paid for the work, or 0
 */
public record Note(String answer, int says, List<Integer> how, Found found, boolean sells, int paid) {

    public Note {
        how = List.copyOf(how);
    }

    /** A finding of whoever publishes the page, and they don't sell the thing. */
    public boolean isAFinding() {
        return found == Found.THIS_PAGE && !sells;
    }
}
