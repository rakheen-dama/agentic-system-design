package com.agenticsystemdesign.humanintheloop.policy;

/**
 * Which actions a person must own. It is code over facts: how much money, how many people, can it be undone. Neither the
 * model's confidence nor its reasons are an input, because a proposal can't vouch for itself.
 *
 * <p>The first rule that matches counts. What it can't see is meaning: it knows that a move touches one order, not that
 * two of the party use a wheelchair.
 */
public final class RiskPolicy {

    static final long DUTY_ABOVE_PENCE = 50_00;
    static final long MANAGER_ABOVE_PENCE = 150_00;
    static final int MANAGER_ABOVE_PEOPLE = 50;

    private RiskPolicy() { }

    public static Verdict judge(Facts facts, Mode mode) {
        if (facts.leftAfterPence() < 0) { // first, so that no mode lets it through
            return new Verdict(Level.NEVER, "more would be refunded than the customer paid");
        }
        if (mode == Mode.ACT_ALL) {
            return new Verdict(Level.ACT, "nothing is asked");
        }
        if (facts.refundedAfterPence() > MANAGER_ABOVE_PENCE) {
            return new Verdict(Level.ASK_MANAGER, refundedMoreThan(MANAGER_ABOVE_PENCE));
        }
        if (facts.people() > MANAGER_ABOVE_PEOPLE) {
            return new Verdict(Level.ASK_MANAGER, "it reaches more than " + MANAGER_ABOVE_PEOPLE + " people");
        }
        if (facts.refundedAfterPence() > DUTY_ABOVE_PENCE) {
            return new Verdict(Level.ASK_DUTY, refundedMoreThan(DUTY_ABOVE_PENCE));
        }
        if (facts.people() > 1 && !facts.reversible()) {
            return new Verdict(Level.ASK_DUTY, "it reaches several people and can't be undone");
        }
        if (mode == Mode.ASK_ALL) {
            return new Verdict(Level.ASK_DUTY, "everything is asked");
        }
        if (facts.people() > 0) {
            return new Verdict(Level.NOTIFY, "a customer notices it: told, not asked");
        }
        return new Verdict(Level.ACT, "no customer notices it");
    }

    /**
     * For an action whose kind a person was already asked about in this run. Their answer counts for the request, not for
     * one amount, so that the agent can't get past it with a smaller one. Silence was an answer too.
     */
    public static Verdict onceAsked(Verdict verdict) {
        return verdict.level() == Level.ACT || verdict.level() == Level.NOTIFY
                ? new Verdict(Level.ASK_DUTY, "a person was already asked about this in this run") : verdict;
    }

    private static String refundedMoreThan(long pence) {
        return "more than £" + pence / 100 + " refunded on this order";
    }
}
