package com.agenticsystemdesign.goalmonitoring.goal;

/**
 * One thing that is still wrong with a rota. Two gaps are the same gap when kind and subject are: that is how a turn
 * can be said to have closed one and opened another. The sentence for the agent isn't part of it, because the
 * volunteers it names change all the time.
 *
 * @param subject the shift, the volunteer, or the volunteer and the half-day
 */
public record Gap(Kind kind, String subject) {

    public enum Kind { EMPTY, UNSUITABLE, DOUBLE_BOOKED, OVERLOADED }

    @Override
    public String toString() {
        return kind + " " + subject;
    }
}
