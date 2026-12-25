package com.agenticsystemdesign.dataanalystagent.read;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;

/** What a text says, and the text without it: words that nothing understands stay there, for somebody to look at. */
record Found<T>(Set<T> values, String rest) {

    /** Stands where something was taken out. No question can hold it: control characters become spaces. */
    static final String GAP = " \u0001 ";

    /** @param phrases tried in this order, so a longer one has to stand before its parts */
    static <T> Found<T> in(String text, List<Phrase<T>> phrases) {
        Set<T> values = new LinkedHashSet<>();
        String rest = text;
        for (Phrase<T> phrase : phrases) {
            rest = phrase.pattern().matcher(rest).replaceAll(match -> {
                List<T> meaning = phrase.meaning().apply(match);
                values.addAll(meaning);
                return meaning.isEmpty() ? Matcher.quoteReplacement(match.group()) : GAP;
            });
        }
        return new Found<>(values, rest);
    }
}
