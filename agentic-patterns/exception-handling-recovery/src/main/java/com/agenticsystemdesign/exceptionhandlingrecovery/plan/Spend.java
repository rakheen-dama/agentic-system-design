package com.agenticsystemdesign.exceptionhandlingrecovery.plan;

import com.agenticsystemdesign.exceptionhandlingrecovery.organiser.Needs;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.TraceEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A plan's model budget. A {@code Run} lives in memory and a plan outlives its process, so the budget is workflow state
 * and every question gets a {@code Run} of its own, as large as the slice that was taken for it.
 *
 * <p>The slice is taken <em>before</em> the question is asked, and what wasn't used comes back with the answer. If no
 * answer comes back, because the worker died, the slice stays taken: the plan is charged the whole slice, never less,
 * even if the lost call cost more. The trace of that question is lost with it.
 */
public final class Spend {

    /** @param turnUsd, turnCalls what one question may take, the gateway's retries included */
    public record Limits(double planUsd, int planCalls, double turnUsd, int turnCalls) { }

    public record Slice(double usd, int calls) { }

    private final Limits limits;
    private final List<TraceEvent> trace = new ArrayList<>();
    private double usd;
    private int calls;

    public Spend(Limits limits) {
        this.limits = limits;
    }

    /** What the next question may cost, or nothing if the plan has used up its calls or its money. */
    public Optional<Slice> take() {
        Slice slice = new Slice(Math.min(limits.turnUsd(), limits.planUsd() - usd),
                Math.min(limits.turnCalls(), limits.planCalls() - calls));
        if (!(slice.usd() > 0) || slice.calls() < 1) {
            return Optional.empty();
        }
        usd += slice.usd();
        calls += slice.calls();
        return Optional.of(slice);
    }

    /** The question was answered, or failed and says what it cost: that is the charge now, not the slice. */
    public void settle(Slice slice, Needs needs) {
        usd += needs.costUsd() - slice.usd();
        calls += needs.calls() - slice.calls();
        trace.addAll(needs.trace());
    }

    public double usd() {
        return usd;
    }

    public int calls() {
        return calls;
    }

    public List<TraceEvent> trace() {
        return List.copyOf(trace);
    }
}
