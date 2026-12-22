package com.agenticsystemdesign.resourceawareoptimization.read;

import com.agenticsystemdesign.resourceawareoptimization.check.ControlTotals;
import com.agenticsystemdesign.resourceawareoptimization.check.Verdict;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelException;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse;
import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.run.LimitException;
import com.agenticsystemdesign.resourceawareoptimization.run.Run;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Asks one tier to read one order, and checks what comes back. Whatever goes wrong becomes an {@link Attempt}: a
 * reading that can't be used or can't be afforded is a reason to go on with the queue, not to stop it.
 */
@Component
public class OrderReader {

    public Attempt read(Run run, Tier tier, Order order) {
        // The reply's own cost leaves out the tries that failed before it, so the run is asked. One call at a time.
        double before = run.totals().costUsd();
        long start = System.nanoTime();
        ModelResponse reply;
        try {
            reply = tier.gateway().complete(run, OrderPrompt.request(tier, order.note()));
        } catch (LimitException refused) { // always means that nothing was sent
            return Attempt.notSent(tier.id(), refused.getMessage() + whatDollars(tier, refused));
        } catch (ModelException failure) {
            if (failure.kind() == ModelException.Kind.CANCELLED) {
                throw failure; // nobody is waiting for the rest of the queue
            }
            long waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            return new Attempt(tier.id(), true, null, failure.getMessage(), run.totals().costUsd() - before, 0, waitedMs);
        }
        Verdict verdict = null;
        String problem = null;
        try {
            verdict = ControlTotals.check(order, OrderPrompt.parse(reply));
        } catch (UnusableReplyException unusable) {
            problem = unusable.getMessage();
        }
        return new Attempt(tier.id(), true, verdict, problem, run.totals().costUsd() - before,
                reply.usage().outputTokens(), reply.modelMs() >= 0 ? reply.modelMs() : reply.latencyMs());
    }

    /** The refusal's message counts dollars, and a reader should know which. */
    private static String whatDollars(Tier tier, LimitException refused) {
        if (refused.limit() != LimitException.Limit.BUDGET) {
            return "";
        }
        return tier.id().billed() ? " (shadow and billed dollars together)" : " (shadow dollars)";
    }
}
