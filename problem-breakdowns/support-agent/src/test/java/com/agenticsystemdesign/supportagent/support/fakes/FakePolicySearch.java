package com.agenticsystemdesign.supportagent.support.fakes;

import com.agenticsystemdesign.supportagent.commerce.CommerceClient;
import com.agenticsystemdesign.supportagent.policy.PolicyPassage;
import com.agenticsystemdesign.supportagent.policy.PolicySearch;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test-only stand-in until WP-B's policy search is integrated (deleted then): one fixed passage for any query, and the
 * port's rule that an order id must be the customer's.
 */
public class FakePolicySearch implements PolicySearch {

    private final CommerceClient commerce;
    private final AtomicInteger searches = new AtomicInteger();

    public FakePolicySearch(CommerceClient commerce) {
        this.commerce = commerce;
    }

    /** How many searches ran, by every case. */
    public int searches() {
        return searches.get();
    }

    @Override
    public List<PolicyPassage> search(String customerId, String query, String orderId, int topK) {
        if (orderId != null && commerce.order(orderId).filter(o -> o.customerId().equals(customerId)).isEmpty()) {
            throw new IllegalArgumentException("This customer has no order " + orderId + ".");
        }
        searches.incrementAndGet();
        return List.of(new PolicyPassage("damaged-on-arrival/2/1", "damaged-on-arrival", 2,
                "Items damaged on arrival", "Refunds", "Report damage within 7 days of delivery. Items up to $60 are "
                + "refunded without a return.", 1.0, List.of("text")));
    }
}
