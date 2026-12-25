package com.agenticsystemdesign.memory.log;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** One sentence as the customer wrote it, and the day they did. Everything else in this module points at one. */
public record Sentence(long id, LocalDate on, String text) {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    /** How it stands in a prompt and on the screen. */
    public String quoted() {
        return "[%d] \"%s\"".formatted(id, text);
    }

    public static String day(LocalDate day) {
        return DAY.format(day);
    }
}
