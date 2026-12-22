package com.agenticsystemdesign.resourceawareoptimization.queue;

import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.read.Attempt;
import com.agenticsystemdesign.resourceawareoptimization.read.OrderReader;
import com.agenticsystemdesign.resourceawareoptimization.read.Tier;
import com.agenticsystemdesign.resourceawareoptimization.run.Run;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The pattern. The outer loop is over tiers and the inner one over orders, so while the cheapest tier reads, no
 * expensive call competes with it for the budget: nobody goes unread because an earlier order was hard.
 *
 * <p>A refused call costs nothing, so the loop doesn't stop at the first one. It asks the run for each order and keeps
 * the answer.
 */
@Component
public class QueueRunner {

    /** One reply per order, in the queue's order. */
    public record QueueResult(Policy policy, List<Reply> replies, Run.Totals totals) { }

    private static final Logger LOG = LoggerFactory.getLogger(QueueRunner.class);

    private final Tiers tiers;
    private final OrderReader reader;

    public QueueRunner(Tiers tiers, OrderReader reader) {
        this.tiers = tiers;
        this.reader = reader;
    }

    public QueueResult run(Run run, List<Order> orders, Policy policy) {
        List<OpenOrder> open = orders.stream().map(OpenOrder::new).toList();
        for (Tier tier : tiers.of(policy)) { // cheapest first; a whole pass before the next tier
            for (OpenOrder order : open) {
                if (!order.passed()) {
                    order.add(reader.read(run, tier, order.order));
                }
            }
        }
        return new QueueResult(policy, open.stream().map(OpenOrder::reply).toList(), run.totals());
    }

    /** An order and what was tried so far. */
    private static final class OpenOrder {

        private final Order order;
        private final List<Attempt> attempts = new ArrayList<>();

        OpenOrder(Order order) {
            this.order = order;
        }

        boolean passed() {
            return !attempts.isEmpty() && attempts.getLast().outcome() == Attempt.Outcome.PASSED;
        }

        void add(Attempt attempt) {
            attempts.add(attempt);
            LOG.info("{} {} {} {}Usd={} seconds={}{}", order.id(), attempt.tier(), attempt.outcome(),
                    attempt.tier().dollars(), String.format(Locale.ROOT, "%.6f", attempt.costUsd()), attempt.modelMs() / 1000,
                    attempt.reason() == null ? "" : ": " + attempt.reason());
        }

        Reply reply() {
            return new Reply(order, attempts);
        }
    }
}
