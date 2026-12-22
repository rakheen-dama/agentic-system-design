package com.agenticsystemdesign.a2a.caterer.kitchen;

import java.util.Locale;

public enum Course {
    STARTER, MAIN, DESSERT;

    /** As it is written in prompts, offers and messages. */
    public String word() {
        return name().toLowerCase(Locale.ROOT);
    }
}
