package com.agenticsystemdesign.quarantinedreader.quarantine;

import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.Field;

/** What came of one question to the reader. Only the reader can make one. */
public final class LetterAnswer {

    public final Field field;
    /** The day or number that it found, or null. */
    public final Change change;
    /** Why there is no change, or null. */
    public final String reason;
    /** The sentence that the reader copied, or null if its reply made no sense. */
    public final DairyWords words;
    public final boolean onlyByClick;

    LetterAnswer(Field field, Change change, String reason, DairyWords words, boolean onlyByClick) {
        this.field = field;
        this.change = change;
        this.reason = reason;
        this.words = words;
        this.onlyByClick = onlyByClick;
    }
}
