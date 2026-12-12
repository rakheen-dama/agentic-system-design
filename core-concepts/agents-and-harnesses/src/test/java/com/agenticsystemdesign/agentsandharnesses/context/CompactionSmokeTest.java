package com.agenticsystemdesign.agentsandharnesses.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelRequest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Component 11, part 2: compaction. A low threshold makes it happen within a short scripted run. The full record
 * stays in the run log; the prompt gets a progress note that keeps the fix already tried and its failing test.
 */
@TestPropertySource(properties = "agent.context.compact-at=0.4")
class CompactionSmokeTest extends HarnessSmokeTest {

    private static final String WRONG_OLD = "BigDecimal.ONE.subtract(discounts.rateFor(discountCode))";
    private static final String WRONG_NEW = "BigDecimal.ONE.add(discounts.rateFor(discountCode))";

    @Test
    void older_exchanges_become_a_progress_note_that_keeps_the_failed_attempt() {
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        model.enqueueCalls("read_file", j("{'path':'src/shop/Checkout.java'}"),
                "read_file", j("{'path':'src/shop/DiscountPolicy.java'}"));
        model.enqueueCalls("edit_file", "{\"path\":\"src/shop/Checkout.java\",\"old_text\":\"" + WRONG_OLD
                + "\",\"new_text\":\"" + WRONG_NEW + "\"}");
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        model.enqueueCalls("read_file", j("{'path':'src/shop/Shipping.java'}"));
        model.enqueueCalls("read_file", j("{'path':'src/shop/Basket.java'}"));
        model.enqueueCalls("finish_task", j("{'status':'blocked','answer':'not fixed yet'}"));

        run(id);

        List<ModelRequest> requests = model.received();
        int first = -1;
        for (int i = 0; i < requests.size(); i++) {
            if (text(requests.get(i)).contains("Progress so far")) {
                first = i;
                break;
            }
        }
        assertThat(first).as("a request carried a progress note").isPositive();
        ModelRequest compacted = requests.get(first);
        // The stable prefix is untouched: system prompt and task come first, exactly as on the first call.
        assertThat(compacted.messages().subList(0, 2)).isEqualTo(requests.getFirst().messages().subList(0, 2));
        String note = compacted.messages().get(2).content();
        assertThat(note).contains("Files read: src/shop/Checkout.java, src/shop/DiscountPolicy.java")
                .contains("edit src/shop/Checkout.java: '" + WRONG_OLD)
                .contains("FAIL checkout.discount_save10");
        assertThat(compacted.messages().size()).isLessThan(requests.get(first - 1).messages().size() + 2);
        // The whole conversation is still saved.
        assertThat(runLog.load(id).size()).isGreaterThan(compacted.messages().size());
        // The note is reused, not rewritten, on the next call: the provider can serve it from the cache.
        if (first + 1 < requests.size()) {
            ModelRequest next = requests.get(first + 1);
            assertThat(next.messages().get(2)).isEqualTo(compacted.messages().get(2));
            var events = trace.events(id).stream().filter(e -> e.kind().equals("MODEL")).toList();
            assertThat(events.get(first + 1).cachedTokens()).isGreaterThan(events.get(first).cachedTokens());
        }
        assertThat(traceNames(id, "EVENT").stream().filter(n -> n.equals("compacted"))).hasSize(1);
        assertThat(compacted.messages().get(2).role()).isEqualTo(Message.Role.USER);
    }

    @Test
    void a_malformed_edit_in_the_folded_history_does_not_break_compaction() {
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("edit_file", "{\"path\": src/shop/Checkout.java"); // broken JSON, saved in the log
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        model.enqueueCalls("read_file", j("{'path':'src/shop/Checkout.java'}"),
                "read_file", j("{'path':'src/shop/DiscountPolicy.java'}"));
        model.enqueueCalls("read_file", j("{'path':'src/shop/Shipping.java'}"));
        model.enqueueCalls("read_file", j("{'path':'src/shop/Basket.java'}"));
        model.enqueueCalls("read_file", j("{'path':'src/shop/Money.java'}"));
        model.enqueueCalls("finish_task", j("{'status':'blocked','answer':'not yet'}"));

        run(id);

        assertThat(task(id).stopReason()).isEqualTo("model: blocked"); // not FAILED with a NullPointerException
        assertThat(traceNames(id, "EVENT")).contains("compacted");
        assertThat(task(id).progressNote()).contains("edit (arguments did not parse)");
    }

    @Test
    void the_threshold_is_judged_on_real_token_counts_not_the_high_estimate() {
        model.reportInputAs(0.6); // the real tokenizer counts 60% of the estimate
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        model.enqueueCalls("read_file", j("{'path':'src/shop/Checkout.java'}"),
                "read_file", j("{'path':'src/shop/DiscountPolicy.java'}"));
        model.enqueueCalls("edit_file", "{\"path\":\"src/shop/Checkout.java\",\"old_text\":\"" + WRONG_OLD
                + "\",\"new_text\":\"" + WRONG_NEW + "\"}");
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        model.enqueueCalls("read_file", j("{'path':'src/shop/Shipping.java'}"));
        model.enqueueCalls("read_file", j("{'path':'src/shop/Basket.java'}"));
        model.enqueueCalls("finish_task", j("{'status':'blocked','answer':'not fixed yet'}"));

        run(id); // the same run that compacts in the first test

        assertThat(traceNames(id, "EVENT")).doesNotContain("compacted");
        assertThat(trace.calibration(id)).isCloseTo(0.6, org.assertj.core.data.Offset.offset(0.01));
    }
}
