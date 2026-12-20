package com.agenticsystemdesign.reflection.check;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** The one way this module compares texts: ignoring case, runs of whitespace, and straight or curly quote marks. */
public final class Texts {

    private static final Pattern BLANK_LINES = Pattern.compile("\\R\\s*\\R");
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?][\"')]?) ");

    private Texts() { }

    public static String normalise(String text) {
        return text.replace('\u2018', '\'').replace('\u2019', '\'').replace('\u201C', '"').replace('\u201D', '"')
                .toLowerCase(Locale.ROOT).replaceAll("(?U)\\s+", " ").strip();
    }

    /**
     * Whether {@code text} has the quoted words, next to each other and in that order. Punctuation around the quote
     * isn't part of it: the critic ends a quote with a full stop where the text goes on with a comma.
     */
    public static boolean hasQuote(String text, String quote) {
        String words = normalise(quote).replaceAll("(?U)^\\W+|\\W+$", "");
        return !words.isEmpty() && normalise(text).contains(words);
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

    public static int countWords(String text) {
        String normalised = normalise(text);
        return normalised.isEmpty() ? 0 : normalised.split(" ").length;
    }
}
