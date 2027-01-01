package com.agenticsystemdesign.deepresearchagent.reader;

import com.agenticsystemdesign.deepresearchagent.library.SavedPage;

/**
 * Does a newer page of the same house take a finding back?
 *
 * @param sentence the sentence of the newer page that says so, or 0
 */
public record AskedAgain(SavedPage newer, Word word, int sentence) {

    public enum Word {
        TAKEN_BACK, STANDS, ABOUT_SOMETHING_ELSE, UNREADABLE,
        /** Nobody asked it: the run's limit came first, or the model was away. */
        NOT_ASKED,
        TOO_LONG
    }
}
