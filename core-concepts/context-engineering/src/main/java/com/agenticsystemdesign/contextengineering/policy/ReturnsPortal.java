package com.agenticsystemdesign.contextengineering.policy;

import com.agenticsystemdesign.contextengineering.store.Store.Customer;
import com.agenticsystemdesign.contextengineering.store.Store.Order;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The returns portal: an outside system the agent can only ask. It books a courier pickup, so it refuses a return
 * while the customer's pickup address is unverified (policy RET-5). Its answer, not the model's description of it,
 * is what goes in the return-attempt log.
 *
 * <p>Each attempt also writes a long processing log, the kind of tool output that would swamp a context window
 * if it went in whole: only its last lines say what went wrong.
 */
public class ReturnsPortal {

    public record Result(boolean created, String reference, String detail, String log) { }

    private final Set<String> verifiedAddresses = ConcurrentHashMap.newKeySet();
    /** The latest processing log per order. In memory: a restart (or a demo reset) loses it, the attempts don't. */
    private final java.util.Map<String, String> logs = new ConcurrentHashMap<>();

    /** The customer confirmed their address with the SMS code (the demo's stand-in for that flow). */
    public void verifyAddress(String customerId) {
        verifiedAddresses.add(customerId);
    }

    public void reset() {
        verifiedAddresses.clear();
        logs.clear();
    }

    public java.util.Optional<String> lastLog(String orderId) {
        return java.util.Optional.ofNullable(logs.get(orderId));
    }

    public boolean addressVerified(Customer customer) {
        return customer.pickupAddressVerified() || verifiedAddresses.contains(customer.id());
    }

    public Result submit(Customer customer, Order order) {
        // Only a created return gets a return reference (R-...); every request gets a request id (Q-...). With an R-
        // reference on failed requests too, a summary quoting it read like a created return (Claude run).
        boolean ok = addressVerified(customer);
        String ref = (ok ? "R-" : "Q-") + UUID.randomUUID().toString().substring(0, 6).toUpperCase(java.util.Locale.ROOT);
        String detail = ok
                ? "Return %s created for %s; courier collection booked.".formatted(ref, order.id())
                : "Pickup address for %s could not be verified. No return was created.".formatted(customer.id());
        String log = log(order, ref, ok);
        logs.put(order.id(), log);
        return new Result(ok, ok ? ref : null, detail, log);
    }

    /** About 1,200 lines of routine processing, then the line that matters. */
    private static String log(Order order, String ref, boolean ok) {
        StringBuilder log = new StringBuilder();
        LocalDateTime t = LocalDateTime.of(2026, 12, 12, 9, 0);
        String[] steps = {"queue.poll worker=returns-3 batch=%d ok", "label.render template=pickup-v2 shard=%d ok",
                "carrier.quote provider=swiftpost zone=%d latency=41ms", "inventory.reserve sku=P-ARC300 slot=%d ok",
                "audit.write table=return_events partition=%d ok", "cache.refresh key=courier-zones gen=%d"};
        for (int i = 0; i < 1200; i++) {
            log.append(t.plusNanos(i * 37_000_000L)).append(" INFO ").append(steps[i % steps.length].formatted(i))
                    .append('\n');
        }
        log.append(t.plusMinutes(1)).append(" INFO return.request order=").append(order.id())
                .append(ok ? " return=" : " request=").append(ref).append('\n');
        if (ok) {
            log.append(t.plusMinutes(1)).append(" INFO courier.book status=BOOKED ref=").append(ref).append('\n');
        } else {
            log.append(t.plusMinutes(1)).append(" WARN address.verify status=UNVERIFIED customer_action=required\n")
                    .append(t.plusMinutes(1)).append(" ERROR return.create status=REJECTED reason=")
                    .append("ADDRESS_NOT_VERIFIED created=false\n");
        }
        return log.toString();
    }
}
