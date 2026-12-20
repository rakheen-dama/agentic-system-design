package com.agenticsystemdesign.reflection.check;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** The one way this module compares texts: ignoring case, runs of whitespace, and straight or curly quote marks. */
public final class Texts {

    private static final Pattern BLANK_LINES = Pattern.compile("\\R\\s*\\R");
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?][\"')]?) ");
    private static final Pattern WORD = Pattern.compile("(?U)\\S*\\w\\S*");

    private Texts() { }

    public static String normalise(String text) {
        return text.replace('\u2018', '\'').replace('\u2019', '\'').replace('\u201C', '"').replace('\u201D', '"')
                .toLowerCase(Locale.ROOT).replaceAll("(?U)\\s+", " ").strip();
    }

    /**
     * Whether {@code text} has the quoted words, whole, next to each other and in that order. Punctuation counts
     * nowhere: the critic ends a quote with a full stop of its own, and a new comma mends nothing.
     */
    public static boolean hasQuote(String text, String quote) {
        String words = wordsOnly(quote);
        return !words.isBlank() && wordsOnly(text).contains(words);
    }

    private static String wordsOnly(String text) {
        return " " + normalise(text).replaceAll("(?U)\\W+", " ").strip() + " ";
    }

    /** Whether {@code text} has the phrase as whole words: "ease" isn't in "please", nor "1 March" in "11 March". */
    public static boolean hasWords(String text, String phrase) {
        return Pattern.compile("(?U)(?<!\\w)" + Pattern.quote(normalise(phrase)) + "(?!\\w)")
                .matcher(normalise(text)).find();
    }

    /**
     * The sentences, normalised. The dot in "harbourline.example" ends none: no space follows it. A blank line does:
     * a heading has no full stop, and mustn't borrow a word from the sentence below it.
     */
    public static List<String> sentences(String text) {
        return BLANK_LINES.splitAsStream(text).flatMap(part -> SENTENCE_END.splitAsStream(normalise(part))).toList();
    }

    /** Split on whitespace. A dash on its own is no word. */
    public static int countWords(String text) {
        return (int) WORD.matcher(text).results().count();
    }
}
