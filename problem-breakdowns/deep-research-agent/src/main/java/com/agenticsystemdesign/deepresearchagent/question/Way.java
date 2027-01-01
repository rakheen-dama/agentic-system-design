package com.agenticsystemdesign.deepresearchagent.question;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Which way a percentage goes: less, more, or a share ("62 percent of the bins"). */
public enum Way {

    LESS("less fewer lower lowers lowered fell fall falls fallen drop drops dropped down cut cuts reduce"
            + " reduces reduced reduction decrease decreases decreased decline declines declined save saves"
            + " saved saving savings"),
    MORE("more higher rose rise rises risen increase increases increased up grow grows grew grown climbed"
            + " jumped above extra additional greater"),
    SHARE("of");

    private static final Pattern WORD = Pattern.compile("[a-z]+");
    private static final Pattern PERCENT_OF = Pattern.compile("(percent|per cent|%) of");

    private final Set<String> words;

    Way(String words) {
        this.words = Set.of(words.split(" "));
    }

    /** The way that one of these words tells, or null. */
    public static Way of(List<String> words) {
        return Stream.of(values()).filter(way -> words.stream().anyMatch(way.words::contains)).findFirst()
                .orElse(null);
    }

    /** The way that a question asks, or null if it doesn't say. */
    public static Way asked(String question) {
        String text = question.toLowerCase(Locale.ROOT);
        Way way = of(words(text).stream().filter(Predicate.not(SHARE.words::contains)).toList());
        return way == null && PERCENT_OF.matcher(text).find() ? SHARE : way;
    }

    public static List<String> words(String text) {
        return WORD.matcher(text).results().map(MatchResult::group).toList();
    }
}
