package com.agenticsystemdesign.promptchaining.check;

/** The three texts, in the order in which the chain writes them. */
public enum TextKind {

    LABEL(null, 50,
            "Write the wall label, in at most 50 words. Say what the object is, who made it and when."),

    AUDIO("Wall label", 60,
            "Write the audio guide text, in at most 60 words, to be read aloud to a visitor in front of the object. "
                    + "Say what the wall label says in spoken sentences of your own, and tell the visitor what to look "
                    + "at. Say who made the object and when."),

    CHILDREN("Audio guide text", 50,
            "Retell the audio guide text for children of about eight, in at most 50 words. Keep the maker's full name "
                    + "and the year.");

    private final String writtenFrom;
    private final int maxWords;
    private final String instruction;

    TextKind(String writtenFrom, int maxWords, String instruction) {
        this.writtenFrom = writtenFrom;
        this.maxWords = maxWords;
        this.instruction = instruction;
    }

    /** The prompt's heading over the text before this one. The label has none: it is written from the facts alone. */
    public String writtenFrom() {
        return writtenFrom;
    }

    public int maxWords() {
        return maxWords;
    }

    public String instruction() {
        return instruction;
    }
}
