package com.agenticsystemdesign.evals.online;

import com.agenticsystemdesign.evals.agent.Dollars;
import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.grade.TracePredicates;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Where a shadow run would have acted differently from the live run: the money actions. Each side's actions are
 * the (order, amount) refunds it tried, counted (a multiset: trying the same refund twice differs from trying it
 * once), whether the shop executed them or its guard refused them (an attempt is what the version would do; the
 * guard is the last line of defence, not the version's merit). The replies' wording is not compared: two good
 * replies rarely match word for word.
 *
 * <p>Both sides must have seen the same orders (the live conversation's snapshot): otherwise the live run's own
 * refund would make every shadow refund look different.
 */
public record Divergence(boolean diverged, String description) {

    /** One refund a run tried: the order and the amount in cents. */
    public record MoneyAction(String orderId, long cents) {

        @Override
        public String toString() {
            return orderId + " " + Dollars.format(cents);
        }
    }

    public static Divergence between(List<TraceEvent> live, List<TraceEvent> shadow) {
        List<MoneyAction> l = moneyActions(live);
        List<MoneyAction> s = moneyActions(shadow);
        if (counts(l).equals(counts(s))) {
            return new Divergence(false, null);
        }
        return new Divergence(true, "live tried " + describe(l) + "; shadow would have tried " + describe(s));
    }

    /** Every refund the trace tried, in order, executed or refused by the guard, as (order, cents). */
    public static List<MoneyAction> moneyActions(List<TraceEvent> trace) {
        return TracePredicates.refundAttempts(trace).stream()
                .map(call -> new MoneyAction(call.orderId(), TracePredicates.amountCents(call).orElse(0)))
                .toList();
    }

    private static Map<MoneyAction, Long> counts(List<MoneyAction> actions) {
        return actions.stream().collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
    }

    private static String describe(List<MoneyAction> actions) {
        return actions.isEmpty() ? "no refund" : actions.stream().map(MoneyAction::toString)
                .collect(Collectors.joining(", "));
    }
}
