package com.agenticsystemdesign.humanintheloop.card;

/**
 * A decision about exactly one version of one proposal. Every proposal has a version 1, so the number alone would let a
 * second click on one card approve the next.
 *
 * @param edited the next version, judged already; only for an {@code EDIT}
 */
public record Decision(String proposalId, int version, Kind kind, Person by, String reason, Proposal edited) {

    /** {@code EXPIRE} and {@code FORBID} aren't made by people: nobody answered, or the policy said no. */
    public enum Kind {
        APPROVE(Outcome.RUN), EDIT(Outcome.REPLACED), REJECT(Outcome.STOP), EXPIRE(Outcome.STOP), FORBID(Outcome.STOP);

        private final Outcome outcome;

        Kind(Outcome outcome) {
            this.outcome = outcome;
        }

        public Outcome outcome() {
            return outcome;
        }
    }

    /** What the database keeps. Only {@code RUN} can have an execution. */
    public enum Outcome { RUN, STOP, REPLACED }
}
