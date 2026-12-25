package com.agenticsystemdesign.memory.file;

/** The seven things a tuner has to know. A subject nobody has told us about still has its line: "not known". */
public enum Subject {

    ADDRESS("where the piano stands", "where the piano stands (street, house, floor)"),
    ACCESS("how to get in", "how to get in (key, code, bell, who opens)"),
    PARKING("where to leave the van", "where to leave the van (a drive, a yard, a car park, outside)"),
    CONTACT("how to reach the customer", "how to reach the customer (phone number, email address)"),
    TIMES("which days or hours suit the customer", "which days or hours suit the customer for a visit"),
    PIANO("which piano it is", "which piano it is (make, kind)"),
    PITCH("which pitch to tune it to", "which pitch to tune it to (440, 435)");

    private final String what;
    private final String help;

    Subject(String what, String help) {
        this.what = what;
        this.help = help;
    }

    public String what() {
        return what;
    }

    /** The same with examples, for the model that looks for it. */
    public String help() {
        return help;
    }

    /** A key opens one house, and a parking space is beside one: they are of no use at the next address. */
    public boolean goesWithTheHouse() {
        return this == ACCESS || this == PARKING;
    }

    /** Do its facts carry the number of a place? */
    public boolean hasPlace() {
        return this == ADDRESS || goesWithTheHouse();
    }
}
