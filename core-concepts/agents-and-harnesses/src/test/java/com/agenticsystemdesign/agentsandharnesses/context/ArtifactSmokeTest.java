package com.agenticsystemdesign.agentsandharnesses.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import org.junit.jupiter.api.Test;

/** Component 11, part 1: a big tool result stays out of the prompt; the model gets an excerpt and a reference. */
class ArtifactSmokeTest extends HarnessSmokeTest {

    @Test
    void the_full_test_log_is_stored_and_the_model_gets_the_failures_and_a_reference() {
        String id = newTask("ISSUE-103", "ana");
        model.enqueueCalls("run_tests", "{}"); // every test: 200+ lines, almost all PASS
        // The second call reads the reference the first result gave.
        model.enqueue(r -> {
            String excerpt = toolResults(r, "run_tests").getFirst();
            String ref = excerpt.substring(1, excerpt.indexOf(':'));
            return com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel.toolCalls(
                    com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel.call("read_artifact",
                            j("{'ref':'" + ref + "','from_line':5,'to_line':7}")));
        });
        model.enqueueReply("ok");

        run(id);

        String excerpt = toolResults(model.received().get(1), "run_tests").getFirst();
        assertThat(excerpt).startsWith("[A-").contains("Call read_artifact")
                .contains("FAIL money.format_rounds_half_up").contains("FAIL receipt.line_matches_charge")
                .contains("passed, 4 failed")
                .doesNotContain("PASS money.format_cents_100");
        assertThat(excerpt.length()).isLessThan(2400);
        assertThat(toolResults(model.received().get(2), "read_artifact").getFirst()).contains("lines 5-7 of");

        // Another task can't read this task's artifact.
        String ref = excerpt.substring(1, excerpt.indexOf(':'));
        String other = newTask("ISSUE-101", "ana");
        model.reset();
        model.enqueueCalls("read_artifact", j("{'ref':'" + ref + "'}"));
        model.enqueueReply("ok");
        run(other);
        assertThat(toolResults(model.received().get(1), "read_artifact").getFirst()).isEqualTo("no artifact " + ref);
    }
}
