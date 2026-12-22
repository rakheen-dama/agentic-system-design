package com.agenticsystemdesign.resourceawareoptimization.queue;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderBook;
import com.agenticsystemdesign.resourceawareoptimization.queue.QueueRunner.QueueResult;
import com.agenticsystemdesign.resourceawareoptimization.report.Answers;
import com.agenticsystemdesign.resourceawareoptimization.report.PolicyReport;
import com.agenticsystemdesign.resourceawareoptimization.run.Run;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Against the real local model, over notes that the queue and the prompt weren't chosen with. It reports how many came
 * out right and asserts only what holds whatever the model answers. About six minutes.
 */
@Tag("live")
@SpringBootTest(properties = {"agent.model.provider=ollama", "agent.tiers.haiku.enabled=false"})
class CascadeLiveTest {

    @Autowired
    QueueRunner runner;

    @Autowired
    OrderBook book;

    @Test
    void theCascadeReadsNotesNobodyTunedFor() {
        Run run = new Run("live", 0.02, 48); // more than the app's cap, so that no second reading is refused
        List<Order> fresh = book.orders("fresh");

        QueueResult result = runner.run(run, fresh, Policy.CASCADE);

        result.replies().forEach(reply -> System.out.println(reply.order().id() + " " + reply.service() + " "
                + reply.text()));
        System.out.println(PolicyReport.of(result, new Answers(book.rightUnits())));
        assertThat(result.replies()).extracting(reply -> reply.order().id())
                .containsExactlyElementsOf(fresh.stream().map(Order::id).toList());
        assertThat(result.totals().costUsd()).isPositive().isLessThanOrEqualTo(0.02);
        assertThat(result.totals().calls()).isBetween(10, 48);
    }
}
