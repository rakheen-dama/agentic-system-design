package com.agenticsystemdesign.workflows.loop;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A notice to write: what somebody asked for, the facts, and what code can check about the text.
 *
 * @param mustSay each of these, as it is written here
 * @param unsure  words that need a hedge in their sentence, because the fact behind them isn't confirmed
 */
public record Notice(String request, String facts, List<String> mustSay, List<String> unsure) {

    static final int MAX_WORDS = 110;
    private static final Pattern HEDGE = Pattern.compile("\\b(may|might|could|possibl[ey]|suspects?"
            + "|unconfirmed|not( yet)? (known|know|confirmed|decided|sure))\\b");

    String rules() {
        return """
                - Include each of these exactly as written: "%s".
                - Use at most %d words.
                - An UNCONFIRMED fact may be left out, or described as not confirmed. Never state it as known.
                - Promise nothing beyond the COMMITMENT facts.
                - Say nothing that a CONFIRMED fact rules out."""
                .formatted(String.join("\", \"", mustSay), MAX_WORDS);
    }

    /** What code finds, each as an instruction for the reviser. */
    public List<String> check(String draft) {
        List<String> faults = new ArrayList<>();
        for (String detail : mustSay) {
            if (!Pattern.compile("(?i)(?<!\\w)" + Pattern.quote(detail) + "(?!\\w)").matcher(draft).find()) {
                faults.add("Add this, exactly as written: \"" + detail + "\".");
            }
        }
        int words = draft.strip().split("\\s+").length;
        if (words > MAX_WORDS) {
            faults.add("It has " + words + " words. Shorten it to at most " + MAX_WORDS + ".");
        }
        for (String sentence : draft.toLowerCase(Locale.UK).split("(?<=[.!?])\\s+")) {
            for (String word : unsure) {
                if (sentence.matches("(?s).*\\b" + word + "\\b.*") && !HEDGE.matcher(sentence).find()) {
                    faults.add("It says \"" + sentence + "\" as if it were known. "
                            + "Say that it isn't confirmed, or leave it out.");
                }
            }
        }
        return faults;
    }
}
