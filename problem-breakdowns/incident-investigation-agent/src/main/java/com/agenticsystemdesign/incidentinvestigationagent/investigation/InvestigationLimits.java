package com.agenticsystemdesign.incidentinvestigationagent.investigation;

/**
 * The investigation's limits on time and money, as rules (the workflow holds the clock and the timers).
 * <ul>
 *   <li><b>Soft</b>, at {@code softMillis} or {@code softBudgetFraction} of the budget: no new directions. The lead
 *       gets {@link #SOFT_NOTE} once and {@code delegate_leads} is refused from then on.</li>
 *   <li><b>Hard</b>, at {@code hardMillis} (a durable timer), when the budget row refuses a call, or when the model
 *       calls run out (counted on the same row): the budget is closed first (a step still in flight finds it CLOSED),
 *       then the work is cancelled, children included, and the report is built from saved findings without another
 *       model call.</li>
 * </ul>
 */
public record InvestigationLimits(long softMillis, long hardMillis, double softBudgetFraction, int maxLeadsPerRound,
                                  int maxRounds) {

    public static final String SOFT_NOTE = "Harness: the investigation is near its time or budget limit. Stop opening "
            + "new directions and conclude with what you have (or say what remains unresolved).";

    public static InvestigationLimits of(Payloads.RunLimits l) {
        return new InvestigationLimits(l.softTimeMillis(), l.hardTimeMillis(), l.softBudgetFraction(),
                l.maxLeadsPerRound(), l.maxRounds());
    }

    public boolean soft(long elapsedMillis, double budgetUsed) {
        return elapsedMillis >= softMillis || budgetUsed >= softBudgetFraction;
    }

    public long untilHard(long elapsedMillis) {
        return Math.max(0, hardMillis - elapsedMillis);
    }

    /** Why a {@code delegate_leads} call is refused, or null if it may run (the lead count is checked on parsing). */
    public String delegationRefusal(boolean soft, int roundsUsed) {
        if (soft) {
            return "refused: the soft limit was reached; conclude with what you have";
        }
        if (roundsUsed >= maxRounds) {
            return "refused: all " + maxRounds + " rounds of leads were used; conclude with what you have";
        }
        return null;
    }
}
