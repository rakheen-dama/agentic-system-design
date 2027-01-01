package com.agenticsystemdesign.multiagentcoordination.mill;

import java.util.Locale;

/** What a party can have, in the order in which it is planned when it goes one after the other. */
public enum Part {
    SUPPER("the supper"), GAMES("the games for the children"), MUSIC("the music");

    private final String inWords;

    Part(String inWords) {
        this.inWords = inWords;
    }

    /** As the prompts call it. */
    public String inWords() {
        return inWords;
    }

    /** As the report and the catalogue call it. */
    @Override
    public String toString() {
        return name().toLowerCase(Locale.ROOT);
    }
}
