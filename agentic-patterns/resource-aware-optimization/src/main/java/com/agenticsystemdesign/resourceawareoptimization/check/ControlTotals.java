package com.agenticsystemdesign.resourceawareoptimization.check;

import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine;
import com.agenticsystemdesign.resourceawareoptimization.orders.Product;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The check that decides whether a better tier is worth buying: do the lines add up to the units and the money on the
 * order form? It can tell that a reading is wrong without knowing the right one, and it costs nothing.
 *
 * <p>Its blind spot is a mistake that cancels out: two products at one price, swapped, have the same two sums.
 */
public final class ControlTotals {

    static final int MOST_PER_LINE = 10_000;

    private ControlTotals() { }

    public static Verdict check(Order order, List<OrderLine> lines) {
        Set<Product> seen = EnumSet.noneOf(Product.class);
        int units = 0;
        long pence = 0;
        for (OrderLine line : lines) {
            if (line.quantity() < 1 || line.quantity() > MOST_PER_LINE) {
                return failed(lines, "a quantity of %d of %s isn't between 1 and %d", line.quantity(),
                        line.product().sku(), MOST_PER_LINE);
            }
            if (!seen.add(line.product())) {
                return failed(lines, "%s is there more than once", line.product().sku());
            }
            units += line.units();
            pence += line.pence();
        }
        if (units != order.formUnits()) {
            return failed(lines, "the lines come to %d units, the form says %d", units, order.formUnits());
        }
        if (pence != order.formPence()) {
            return failed(lines, "the lines come to £%.2f, the form says £%.2f", pence / 100.0,
                    order.formPence() / 100.0);
        }
        return new Verdict.Passed(lines);
    }

    private static Verdict failed(List<OrderLine> lines, String why, Object... numbers) {
        return new Verdict.Failed(lines, String.format(Locale.ROOT, why, numbers));
    }
}
