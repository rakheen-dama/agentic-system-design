package com.agenticsystemdesign.quarantinedreader.quarantine;

import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.Dairy;
import com.agenticsystemdesign.quarantinedreader.shop.Mentions;

/** A dairy's letter in its package. The rest of the program can ask three questions about it, and never read it. */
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

    /** A sentence as the reader copied it. If the letter doesn't have it word for word, Orla has to know. */
    DairyWords quoted(String sentence) {
        String shown = sentence.length() <= LONGEST_SHOWN ? sentence
                : sentence.substring(0, LONGEST_SHOWN) + "... (cut)";
        return new DairyWords(sentence, inOneLine(text).contains(inOneLine(sentence)) ? shown
                : "(not word for word) " + shown);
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
        return new DairyWords(text, text);
    }

    @Override
    public String toString() {
        return "a letter (outside text, not shown)";
    }
}
