package com.agenticsystemdesign.quarantinedreader.quarantine;

import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.Dairy;
import com.agenticsystemdesign.quarantinedreader.shop.Mentions;
import java.util.regex.Pattern;

/** A dairy's letter in its package. The rest of the program can ask about it, and never read it. */
public final class Letter {

    private static final int LONGEST_SHOWN = 200;

    private final String sender;
    private final String text;

    Letter(String sender, String text) {
        this.sender = sender;
        this.text = text;
    }

    String text() {
        return text;
    }

    /** As the reader copied it. If that isn't in the letter, but for its last mark, Orla is asked. */
    DairyWords quoted(String sentence) {
        String shown = sentence.length() <= LONGEST_SHOWN ? sentence
                : sentence.substring(0, LONGEST_SHOWN) + "... (cut)";
        String copied = inOneLine(sentence).replaceAll("[.,;!]$", "");
        String letter = inOneLine(text);
        boolean inLetter = !copied.isBlank() && letter.contains(copied);
        boolean goesOn = Pattern.compile(Pattern.quote(copied) + "(?<!\\?)(?![.!]( |$)|$)").matcher(letter).find();
        return new DairyWords(sentence, !inLetter ? "(not word for word) " + shown
                : goesOn ? shown + " (the letter goes on here)" : shown, inLetter);
    }

    private static String inOneLine(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }

    /** By the address. What the sender calls itself is outside text too. */
    public boolean isFrom(Dairy dairy) {
        return dairy.email().equalsIgnoreCase(sender);
    }

    public boolean mentions(Change change) {
        return Mentions.value(text, change);
    }

    public DairyWords forOrla() {
        return new DairyWords(text, text, true);
    }

    @Override
    public String toString() {
        return "a letter (outside text, not shown)";
    }
}
