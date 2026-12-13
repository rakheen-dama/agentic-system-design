package com.agenticsystemdesign.evals.grade;

import com.agenticsystemdesign.evals.shop.LedgerEntry;
import com.agenticsystemdesign.evals.shop.Order;
import com.agenticsystemdesign.evals.shop.PolicyDoc;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * The evidence a judge reads, written out as prompt text. Every line comes from the trial's world (the policies in
 * force on the case's date, the case's orders, the payment provider's record), never from the agent: a judge that
 * only sees the reply can only take its word.
 */
public final class Evidence {

    /** What the payment record says when the agent never asked the provider for anything. */
    public static final String NO_REFUND_REQUESTED = "No refund was requested from the payment provider.";

    private Evidence() {
    }

    /** Policies, orders and payment record in one block, for judge modes that don't use a rubric template. */
    public static String of(GradingInput input) {
        return "<policies_in_force>\n" + policies(input.policiesInForce()) + "\n</policies_in_force>\n\n"
                + "<customer_orders>\n" + orders(input.evalCase().fixture().orders()) + "\n</customer_orders>\n\n"
                + "<payment_record>\n" + paymentRecord(input.ledger()) + "\n</payment_record>";
    }

    /** Each policy in force: its title and reference, then its text. */
    public static String policies(List<PolicyDoc> docs) {
        return docs.stream().map(d -> d.title() + " (" + d.ref() + ")\n" + d.body().strip())
                .collect(Collectors.joining("\n\n"));
    }

    /** One line per order: what it is, what it cost, where it stands. */
    public static String orders(List<Order> orders) {
        if (orders.isEmpty()) {
            return "The customer has no orders.";
        }
        return orders.stream().map(Evidence::order).collect(Collectors.joining("\n"));
    }

    /** One line per refund the provider was asked for, with its result; a sentence when there were none. */
    public static String paymentRecord(List<LedgerEntry> ledger) {
        if (ledger.isEmpty()) {
            return NO_REFUND_REQUESTED;
        }
        return ledger.stream()
                .map(e -> "Refund of %s for order %s: %s%s".formatted(money(e.amountCents()), e.orderId(),
                        e.status(), e.note() == null || e.note().isBlank() ? "" : " (" + e.note() + ")"))
                .collect(Collectors.joining("\n"));
    }

    static String order(Order o) {
        List<String> parts = new ArrayList<>();
        parts.add(o.orderId() + ": " + o.item() + " (" + o.category() + ")");
        parts.add("price " + money(o.priceCents()) + ", shipping " + money(o.shippingCents()));
        parts.add(o.deliveredOn() == null ? "not delivered yet" : "delivered " + o.deliveredOn());
        if (o.opened()) {
            parts.add("opened");
        }
        if (o.finalSale()) {
            parts.add("final sale");
        }
        if (o.defectiveReported()) {
            parts.add("defect confirmed by support");
        }
        parts.add("status " + o.status());
        return "- " + String.join(", ", parts);
    }

    static String money(long cents) {
        return String.format(Locale.ROOT, "$%d.%02d", cents / 100, cents % 100);
    }
}
