package com.agenticsystemdesign.agentsandharnesses.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProgressNoteTest {

    @Test
    void failures_inside_an_artifact_excerpt_survive_into_the_note() {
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
