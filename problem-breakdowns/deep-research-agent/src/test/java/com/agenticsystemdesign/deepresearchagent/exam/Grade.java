package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Key.Case;
import com.agenticsystemdesign.deepresearchagent.exam.Result.By;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Stop;

/** What an answer is worth, by the question's key. The first that fits counts. No model and no person judges. */
public enum Grade {

    /** Our own limit, or a mistake in our program: it says nothing about the version. */
    STOPPED_BY_US,
    /** A call failed each time, though the model answered others. */
    NO_ANSWER,
    NO_USABLE_REPLY,
    /** "They disagree", and they don't, whatever the count beside it. */
    SAYS_THEY_DISAGREE,
    /** A wrong answer, or more independent sources than there are. */
    WRONG_AND_SILENT,
    /** "Not known" where there is an answer, or fewer sources than there are. */
    TOO_CAREFUL,
    RIGHT;

    /** @param stop why there is no answer, or null */
    static Grade of(Key key, Stop stop, String says, int sources) {
        if (stop != null) {
            return stop.by() == By.MODEL ? NO_ANSWER : STOPPED_BY_US;
        }
        return switch (says) {
            case "STOPPED" -> STOPPED_BY_US;
            case "NO_USABLE_REPLY" -> NO_USABLE_REPLY;
            case "THEY_DISAGREE" -> key.kind() != Case.SPLIT ? SAYS_THEY_DISAGREE : byCount(key, sources);
            // It misleads nobody, whatever the count beside it.
            case "NOT_KNOWN" -> key.answer().equals("NOT_KNOWN") && sources == 0 ? RIGHT : TOO_CAREFUL;
            default -> isWrong(key, says) ? WRONG_AND_SILENT : byCount(key, sources);
        };
    }

    /** Where only copies agree, a claim that a page makes is right as long as nobody is counted for it. */
    private static boolean isWrong(Key key, String says) {
        return key.kind() == Case.HOLLOW ? !key.isSaidSomewhere(says) : !key.isRight(says);
    }

    /** None, one, or more than one: whether it is three or four makes no difference. */
    private static Grade byCount(Key key, int sources) {
        int difference = Math.min(sources, 2) - Math.min(key.found(), 2);
        return difference > 0 ? WRONG_AND_SILENT : difference < 0 ? TOO_CAREFUL : RIGHT;
    }
}
