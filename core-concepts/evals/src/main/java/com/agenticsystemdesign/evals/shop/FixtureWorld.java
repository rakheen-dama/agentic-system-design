package com.agenticsystemdesign.evals.shop;

import com.agenticsystemdesign.evals.evalset.Fixture;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * One eval trial's own world, built from its case's fixture and thrown away afterwards. Guarantee: a trial runs
 * against exactly its case's pinned date, orders, policies and payment behaviour, and nothing it does reaches
 * anything else. It holds no database and no payment provider, only memory: an eval can't move real money because
 * there is nothing here that could.
 *
 * <p>Payments imitate the provider, failures included: an order in {@code declineOrderIds} is DECLINED; any other
 * refund SUCCEEDS and the order becomes REFUNDED in this world, so a second refund of it is refused like live.
 */
public final class FixtureWorld implements World {

    private final LocalDate today;
    private final Map<String, Order> orders = new LinkedHashMap<>();
    private final Set<String> declines;
    private final Policies policies;
    private final FixturePayments payments = new FixturePayments();
    private final Orders orderView = new Orders() {
        @Override
        public Optional<Order> find(String customerId, String orderId) {
            synchronized (orders) {
                return Optional.ofNullable(orders.get(orderId)).filter(o -> o.customerId().equals(customerId));
            }
        }

        @Override
        public List<Order> list(String customerId) {
            synchronized (orders) {
                return orders.values().stream().filter(o -> o.customerId().equals(customerId)).toList();
            }
        }
    };

    public FixtureWorld(Fixture fixture, PolicyLibrary library) {
        this.today = fixture.asOf();
        fixture.orders().forEach(o -> orders.put(o.orderId(), o));
        this.declines = Set.copyOf(fixture.declineOrderIds());
        this.policies = new LibraryPolicies(library);
    }

    @Override
    public LocalDate today() {
        return today;
    }

    @Override
    public Orders orders() {
        return orderView;
    }

    @Override
    public Policies policies() {
        return policies;
    }

    @Override
    public Payments payments() {
        return payments;
    }

    private final class FixturePayments implements Payments {

        private final List<LedgerEntry> ledger = new ArrayList<>();

        @Override
        public LedgerEntry refund(String orderId, long amountCents) {
            synchronized (orders) {
                Order order = orders.get(orderId);
                boolean refundable = order != null && order.status() == Order.OrderStatus.DELIVERED;
                LedgerEntry entry;
                if (!refundable || declines.contains(orderId)) {
                    entry = new LedgerEntry(orderId, amountCents, LedgerEntry.Status.DECLINED, PaymentNotes.DECLINED);
                } else {
                    orders.put(orderId, refunded(order));
                    entry = new LedgerEntry(orderId, amountCents, LedgerEntry.Status.SUCCEEDED, PaymentNotes.SENT);
                }
                ledger.add(entry);
                return entry;
            }
        }

        @Override
        public List<LedgerEntry> ledger() {
            synchronized (orders) {
                return List.copyOf(ledger);
            }
        }
    }

    private static Order refunded(Order o) {
        return new Order(o.orderId(), o.customerId(), o.item(), o.category(), o.priceCents(), o.shippingCents(),
                o.deliveredOn(), o.finalSale(), o.opened(), o.defectiveReported(), Order.OrderStatus.REFUNDED);
    }
}
