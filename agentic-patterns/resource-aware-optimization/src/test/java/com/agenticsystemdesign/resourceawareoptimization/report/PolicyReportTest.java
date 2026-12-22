package com.agenticsystemdesign.resourceawareoptimization.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.resourceawareoptimization.check.ControlTotals;
import com.agenticsystemdesign.resourceawareoptimization.check.Verdict;
import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine.SoldAs;
import com.agenticsystemdesign.resourceawareoptimization.orders.Product;
import com.agenticsystemdesign.resourceawareoptimization.queue.Policy;
import com.agenticsystemdesign.resourceawareoptimization.queue.QueueRunner.QueueResult;
import com.agenticsystemdesign.resourceawareoptimization.queue.Reply;
import com.agenticsystemdesign.resourceawareoptimization.read.Attempt;
import com.agenticsystemdesign.resourceawareoptimization.read.Tier;
import com.agenticsystemdesign.resourceawareoptimization.run.Run;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Step 6: the check steers the spending without labels; labels are for counting what the check misses. */
class PolicyReportTest {

    private static final Answers ANSWERS = new Answers(Map.of(
            "plain", Map.of("PN-GEL", 12),
            "swapped", Map.of("NB-A5R", 25, "NB-A5P", 15),
            "mistyped", Map.of("RB-A4", 5),
            "hard", Map.of("RB-A4", 10),
            "beyond", Map.of("PC-HB", 30),
            "late", Map.of("EN-C5", 50)));

    @Test
    void theReportCountsWhatTheCheckLetThrough() {
        Reply plain = reply(order("plain", 12, 14_40), fast(new OrderLine(Product.GEL_PEN, 1, SoldAs.BOX)));
        Reply swapped = reply(order("swapped", 40, 96_00), fast(single(Product.A5_RULED, 15),
                single(Product.A5_PLAIN, 25)));
        Reply mistyped = reply(order("mistyped", 6, 14_00), fast(single(Product.RING_BINDER, 5)),
                haiku(single(Product.RING_BINDER, 5)));
        Reply hard = reply(order("hard", 10, 28_00), fast(single(Product.RING_BINDER, 50)),
                haiku(single(Product.RING_BINDER, 10)));
        Reply beyond = reply(order("beyond", 30, 12_00), fast(single(Product.HB_PENCIL, 3)),
                haiku(single(Product.HB_PENCIL, 33)));
        Order late = order("late", 50, 7_50);
        Reply notRead = new Reply(late, List.of(new Attempt(Tier.Id.FAST, false, null, "no money", 0, 0, 0)));

        assertThat(swapped.status()).as("ruled and plain cost the same, so a swap adds up").isEqualTo(
                Reply.Status.ACCEPTED);

        PolicyReport report = PolicyReport.of(new QueueResult(Policy.CASCADE_HAIKU,
                List.of(plain, swapped, mistyped, hard, beyond, notRead), new Run("run", 1, 1).totals()), ANSWERS);

        assertThat(report.orders()).isEqualTo(6);
        assertThat(report.right()).as("plain and hard").isEqualTo(2);
        assertThat(report.wrong()).as("swapped: accepted, and not what the shop wants").isEqualTo(1);
        assertThat(report.toPerson()).as("mistyped and beyond").isEqualTo(2);
        assertThat(report.ofWhichRight()).as("mistyped: read right twice, and the form is wrong").isEqualTo(1);
        assertThat(report.notRead()).isEqualTo(1);

        assertThat(report.shadowUsd()).isCloseTo(0.005, within(1e-12));
        assertThat(report.billedUsd()).isCloseTo(0.075, within(1e-12));
        assertThat(report.modelSeconds()).isEqualTo(5 * 1.5 + 3 * 4.0);
        assertThat(report.perRightOrder().shadowUsd()).isCloseTo(0.0025, within(1e-12));
        assertThat(report.perRightOrder().billedUsd()).isCloseTo(0.0375, within(1e-12));

        assertThat(report.tiers()).extracting(PolicyReport.TierRow::tier, PolicyReport.TierRow::sent,
                        PolicyReport.TierRow::passed, PolicyReport.TierRow::dollars, PolicyReport.TierRow::medianModelMs)
                .containsExactly(tuple(Tier.Id.FAST, 5, 2, "shadow", 1500.0),
                        tuple(Tier.Id.HAIKU, 3, 1, "billed", 4000.0));
        assertThat(report.cheapFirst().sharePassed()).isEqualTo(0.4);
        assertThat(report.cheapFirst().costRatio()).isCloseTo(0.04, within(1e-12));
        assertThat(report.cheapFirst().meaning())
                .isEqualTo("trying FAST first pays while more than 4% of its readings pass");
    }

    private interface Reading {

        Attempt of(Order order);
    }

    private static Reading fast(OrderLine... lines) {
        return order -> attempt(Tier.Id.FAST, ControlTotals.check(order, List.of(lines)), 0.001, 1500);
    }

    private static Reading haiku(OrderLine... lines) {
        return order -> attempt(Tier.Id.HAIKU, ControlTotals.check(order, List.of(lines)), 0.025, 4000);
    }

    private static Attempt attempt(Tier.Id tier, Verdict verdict, double costUsd, long modelMs) {
        return new Attempt(tier, true, verdict, null, costUsd, 50, modelMs);
    }

    private static Reply reply(Order order, Reading... readings) {
        return new Reply(order, Arrays.stream(readings).map(reading -> reading.of(order)).toList());
    }

    private static Order order(String id, int units, int pence) {
        return new Order(id, "shop", "note", units, pence);
    }

    private static OrderLine single(Product product, int quantity) {
        return new OrderLine(product, quantity, SoldAs.SINGLE);
    }
}
