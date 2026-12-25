package com.agenticsystemdesign.dataanalystagent.read;

import java.util.List;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * A way of saying something that code understands, such as "per cinema" or "2 to 15 March".
 *
 * @param meaning what a match says; nothing if it makes no sense, such as 31 February
 */
record Phrase<T>(Pattern pattern, Function<MatchResult, List<T>> meaning) {

    /** @param regex matched in small letters, and at the start of a word */
    static <T> Phrase<T> of(String regex, Function<MatchResult, List<T>> meaning) {
        return new Phrase<>(Pattern.compile("\\b(?:" + regex + ")"), meaning);
    }
}
