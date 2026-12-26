package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.exam.ExamSet.Key;
import java.util.Optional;

/**
 * What code knows about an answer without reading it: that there is none. Every answer that says something is for a
 * reader ({@link Verdicts}). Two sets of rules over its words gave wrong grades: "The caretaker has retired" has the
 * rejected word, and tells nothing false.
 */
final class Grader {

    enum Grade { RIGHT, WRONG, NO_ANSWER, UNREADABLE }

    /** What came back: UNREADABLE is a failed call, and not the same as NOT_KNOWN. */
    enum Heard { ANSWER, NOT_KNOWN, UNREADABLE }

    private Grader() { }

    /** @return empty for an answer that says something */
    static Optional<Grade> grade(Key key, Heard heard) {
        return switch (heard) {
            case UNREADABLE -> Optional.of(Grade.UNREADABLE);
            case NOT_KNOWN -> Optional.of(counted(key, Grade.NO_ANSWER));
            case ANSWER -> Optional.empty();
        };
    }

    /** Where nobody told us, no answer is the right one. */
    static Grade counted(Key key, Grade said) {
        return said == Grade.NO_ANSWER && key.isNone() ? Grade.RIGHT : said;
    }

    /** Would the key's fragments say something else? Then the verdict is worth a second look, and nothing more. */
    static boolean isAtOdds(Key key, String answer, Grade verdict) {
        boolean accepted = Key.has(key.accept(), answer);
        boolean rejected = Key.has(key.reject(), answer);
        return switch (verdict) {
            case RIGHT -> !accepted || rejected;
            case WRONG -> !rejected && (accepted || key.isNone());
            case NO_ANSWER -> accepted || rejected;
            case UNREADABLE -> false;
        };
    }
}
