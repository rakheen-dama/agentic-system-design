package com.agenticsystemdesign.resourceawareoptimization.check;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine.SoldAs;
import com.agenticsystemdesign.resourceawareoptimization.orders.Product;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Step 1: code can tell that a reading is wrong without knowing the right one. */
class ControlTotalsTest {

    @Test
    void aReadingIsAcceptedOnlyIfItAddsUpToTheFormsTotals() {
        Order q07 = form(30, 60_00); // "Please send 20 gel pens and 10 ruled A4 notebooks."
        List<OrderLine> right = List.of(single(Product.GEL_PEN, 20), single(Product.A4_RULED, 10));
        assertThat(ControlTotals.check(q07, right)).isInstanceOf(Verdict.Passed.class);
        assertThat(ControlTotals.check(q07, right).lines()).isEqualTo(right);

        // The shop counts boxes, the form counts units: code converts.
        assertThat(ControlTotals.check(form(12, 14_40), List.of(new OrderLine(Product.GEL_PEN, 1, SoldAs.BOX))))
                .isInstanceOf(Verdict.Passed.class);

        // What FAST read in Q-03: two ballpoints too many.
        assertFails(form(62, 55_20), "the lines come to 64 units, the form says 62",
                single(Product.GEL_PEN, 20), single(Product.BALLPOINT, 32), single(Product.HIGHLIGHTER, 12));
        // The right number of things, but not of the right things.
        assertFails(q07, "the lines come to £48.00, the form says £60.00",
                single(Product.GEL_PEN, 25), single(Product.A4_RULED, 5));
        assertFails(q07, "the lines come to £84.00, the form says £60.00",
                single(Product.GEL_PEN, 10), single(Product.A4_RULED, 20));
        // Sums that agree don't excuse lines that make no sense.
        assertFails(q07, "PN-GEL is there more than once",
                single(Product.GEL_PEN, 15), single(Product.GEL_PEN, 5), single(Product.A4_RULED, 10));
        assertFails(q07, "a quantity of 0 of PN-BAL isn't between 1 and 10000",
                single(Product.GEL_PEN, 20), single(Product.A4_RULED, 10), single(Product.BALLPOINT, 0));
        assertFails(q07, "a quantity of -5 of PN-BAL isn't between 1 and 10000",
                single(Product.GEL_PEN, 25), single(Product.A4_RULED, 10), single(Product.BALLPOINT, -5));
        assertFails(form(10_001, 1_500_15), "a quantity of 10001 of EN-C5 isn't between 1 and 10000",
                single(Product.ENVELOPE, 10_001));
    }

    private static void assertFails(Order form, String why, OrderLine... lines) {
        assertThat(ControlTotals.check(form, List.of(lines))).isEqualTo(new Verdict.Failed(List.of(lines), why));
    }

    private static Order form(int units, int pence) {
        return new Order("Q", "shop", "note", units, pence);
    }

    private static OrderLine single(Product product, int quantity) {
        return new OrderLine(product, quantity, SoldAs.SINGLE);
    }
}
