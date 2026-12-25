package com.agenticsystemdesign.promptchaining.check;

import com.agenticsystemdesign.promptchaining.exhibit.WholeWords;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** What code can see in a text: names, years, numbers in digits, and length. Not what the sentences claim. */
final class Texts {

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,:]\\d+)*");
    private static final Pattern WORD = Pattern.compile("\\S*\\w\\S*");

    private Texts() { }

    static boolean names(String text, String name) {
        return WholeWords.in(plain(text), plain(name));
    }

    /** "1866." and "c.1866" give the year 1866; "18661" and "1,866" don't. */
    static boolean givesYear(String text, int year) {
        return Pattern.compile("(?<!\\d)" + year + "(?!\\d)").matcher(text).find();
    }

    static Set<String> numbers(String text) {
        return NUMBER.matcher(text).results().map(MatchResult::group).collect(Collectors.toCollection(TreeSet::new));
    }

    static long words(String text) {
        return WORD.matcher(text).results().count();
    }

    /** Lower case, single spaces, no Markdown asterisks, straight apostrophes, accents joined to letters. */
    private static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC)
                .replace("*", "").replace('\u2019', '\'').replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
