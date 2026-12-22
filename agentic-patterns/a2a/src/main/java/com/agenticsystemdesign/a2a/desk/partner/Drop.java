package com.agenticsystemdesign.a2a.desk.partner;

/** For the demo: where the line breaks, once per order. The partner has the order by then, and we may have nothing. */
public enum Drop {
    NEVER(-1), BEFORE_FIRST_EVENT(0), MIDWAY(3);

    /** How many events of the first stream arrive. */
    final int events;

    Drop(int events) {
        this.events = events;
    }
}
