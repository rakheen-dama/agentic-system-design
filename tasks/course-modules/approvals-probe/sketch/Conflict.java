package com.agenticsystemdesign.approvals;

/** A click that doesn't count. */
public class Conflict extends RuntimeException {
    Conflict(String why) {
        super(why);
    }
}
