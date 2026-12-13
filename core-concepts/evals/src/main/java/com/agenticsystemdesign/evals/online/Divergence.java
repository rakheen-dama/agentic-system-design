package com.agenticsystemdesign.evals.online;

import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.grade.TracePredicates;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Where a shadow run would have acted differently from the live run: the money actions. Each side's actions are
 * the set of (order, amount) refunds it tried, whether the shop executed them or its guard refused them (an
 * attempt is what the version would do; the guard is the last line of defence, not the version's merit). The
 * replies' wording is not compared: two good replies rarely match word for word.
 *
 * <p>Both sides must have seen the same orders (the live conversation's snapshot): otherwise the live run's own
 * refund would make every shadow refund look different.
 */
public record Divergence(boolean diverged, String description) {

    /** One refund a run tried: the order and the amount in cents. */
    public record MoneyAction(String orderId, long cents) {

        @Override
        public String toString() {
            return orderId + " " + TracePredicates.dollars(cents);
        }
    }

    public static Divergence between(List<TraceEvent> live, List<TraceEvent> shadow) {
        Set<MoneyAction> l = moneyActions(live);
        Set<MoneyAction> s = moneyActions(shadow);
        if (l.equals(s)) {
            return new Divergence(false, null);
        }
        return new Divergence(true, "live tried " + describe(l) + "; shadow would have tried " + describe(s));
    }

    /** Every refund the trace tried, executed or refused by the guard, as (order, cents). */
    public static Set<MoneyAction> moneyActions(List<TraceEvent> trace) {
        Set<MoneyAction> actions = new LinkedHashSet<>();
        for (TraceEvent call : TracePredicates.refundAttempts(trace)) {
            actions.add(new MoneyAction(call.orderId(), TracePredicates.amountCents(call).orElse(0)));
        }
        return actions;
    }

    private static String describe(Set<MoneyAction> actions) {
        return actions.isEmpty() ? "no refund" : actions.stream().map(MoneyAction::toString)
                .collect(Collectors.joining(", "));
    }
}
