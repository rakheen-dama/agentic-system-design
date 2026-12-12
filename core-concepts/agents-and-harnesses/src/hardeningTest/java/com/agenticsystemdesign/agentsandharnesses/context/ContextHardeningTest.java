package com.agenticsystemdesign.agentsandharnesses.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel;
import java.util.List;
import org.springframework.test.context.TestPropertySource;

/**
 * Hardening, not the lesson: compaction over a malformed call in the folded history, and failures inside an
 * artifact excerpt surviving into the note. The lesson's path is in src/test.
 */
@TestPropertySource(properties = "agent.context.compact-at=0.4")
class ContextHardeningTest extends HarnessSmokeTest {

    @Test
    void aMalformedEditInTheFoldedHistoryDoesNotBreakCompaction() {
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
    void failuresInsideAnArtifactExcerptSurviveIntoTheNote() {
        var call = ScriptedModel.call("run_tests", "{}");
        String excerpt = """
                [A-3: 210 lines, 6100 chars. Showing the first and last lines and every FAIL/ERROR line.]
                6| FAIL money.format_rounds_half_up: expected <6.50> but was <6.49>
                210| 206 passed, 1 failed
                """;
        String note = ProgressNote.write(List.of(), List.of(Message.assistant("", List.of(call)),
                Message.toolResult(call, excerpt)));

        assertThat(note).contains("FAIL money.format_rounds_half_up").contains("206 passed, 1 failed");
    }
}
