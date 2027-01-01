package com.agenticsystemdesign.multiagentcoordination.mill;

import java.util.Arrays;

/** The three rooms. {@code text} is what a model reads about them, the rest is what code checks. */
public enum Room {
    MILL_FLOOR(120, true, true, true, 23, "indoors, up to 120 guests, sockets, no steps."),
    LOFT(45, true, true, false, 23, "indoors, up to 45 guests, sockets, only by a steep stair."),
    YARD(150, false, false, true, 21, "open air, up to 150 guests, no sockets, no steps. Closes at 21:00.");

    private final int guests;
    private final boolean sockets;
    private final boolean indoors;
    private final boolean withoutSteps;
    private final int closes;
    private final String text;

    Room(int guests, boolean sockets, boolean indoors, boolean withoutSteps, int closes, String text) {
        this.guests = guests;
        this.sockets = sockets;
        this.indoors = indoors;
        this.withoutSteps = withoutSteps;
        this.closes = closes;
        this.text = text;
    }

    public static boolean canHold(int guests) {
        return Arrays.stream(values()).anyMatch(room -> room.guests >= guests);
    }

    public int guests() {
        return guests;
    }

    public boolean sockets() {
        return sockets;
    }

    public boolean indoors() {
        return indoors;
    }

    public boolean withoutSteps() {
        return withoutSteps;
    }

    public int closes() {
        return closes;
    }

    public String text() {
        return name() + ": " + text;
    }
}
