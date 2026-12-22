package com.agenticsystemdesign.exceptionhandlingrecovery.booking;

/** What every day out consists of, in the order it is booked. It is no use without all three. */
public enum Need {
    HALL("hall"), COACH("coach"), LUNCH("lunch");

    private final String label;

    Need(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
