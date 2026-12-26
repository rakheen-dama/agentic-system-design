package com.agenticsystemdesign.quarantinedreader.quarantine;

import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.Mentions;

/** What a dairy wrote, for Orla's eyes. Other packages can carry it, and only {@link LetterPage} prints it. */
public final class DairyWords {

    private final String text;
    private final String shown;
    /** Whether they stand in the letter, word for word. A reader can also write a sentence of its own, or none. */
    public final boolean inLetter;

    /** @param shown the same words, as Orla sees them */
    DairyWords(String text, String shown, boolean inLetter) {
        this.text = text;
        this.shown = shown;
        this.inLetter = inLetter;
    }

    String shown() {
        return shown;
    }

    /** The sentence names days or numbers, and the value taken from it isn't one of them. */
    public boolean contradict(Change change) {
        return Mentions.others(text, change);
    }

    @Override
    public String toString() {
        return "(the dairy's words, not shown)";
    }
}
