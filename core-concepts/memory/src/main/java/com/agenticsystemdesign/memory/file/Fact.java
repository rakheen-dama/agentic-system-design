package com.agenticsystemdesign.memory.file;

import com.agenticsystemdesign.memory.log.Sentence;
import java.time.LocalDate;

/**
 * A subject, the sentence that tells it, and when that holds: from {@code begins} until the day before {@code ends}. The
 * end is worked out by the view {@code period}; nobody writes it.
 *
 * @param place    which house a key or a parking space belongs to: 1 is the first we heard of. Null for other subjects
 * @param sentence null once it was forgotten: then only the dates are left
 * @param ends     null while nothing has ended it
 * @param endedBy  the fact that begins on that day
 */
public record Fact(long id, Subject subject, Integer place, Sentence sentence, LocalDate begins, LocalDate ends,
                   Long endedBy, boolean seen) {

    public boolean hasWords() {
        return sentence != null;
    }

    public boolean holdsOn(LocalDate day) {
        return !begins.isAfter(day) && (ends == null || ends.isAfter(day));
    }

    public boolean hasEndedBy(LocalDate day) {
        return ends != null && !ends.isAfter(day);
    }

    /** Something learned later can begin on the same day or before: then this one was never true. */
    public boolean everHolds() {
        return ends == null || ends.isAfter(begins);
    }

    /** The same fact, ended where the next one begins. */
    public Fact endedBy(Fact next) {
        return new Fact(id, subject, place, sentence, begins, next.begins, next.id, seen);
    }
}
