package com.agenticsystemdesign.promptchaining.exhibit;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Finds a name in a text as whole words, in any case: "Varrick" is in "VARRICK's", and not in "Varrickson". */
public final class WholeWords {

    private static final String LETTER_OR_DIGIT = "[\\p{L}\\p{M}\\p{N}]";

    private WholeWords() { }

    public static boolean in(String text, String name) {
        String before = "(?<!" + LETTER_OR_DIGIT + ")";
        String after = "(?!" + LETTER_OR_DIGIT + ")";
        return Pattern.compile(before + Pattern.quote(joinAccents(name)) + after,
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(joinAccents(text)).find();
    }

    /** An accent can be stored in two ways: as part of its letter, or after it. */
    private static String joinAccents(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }
}
