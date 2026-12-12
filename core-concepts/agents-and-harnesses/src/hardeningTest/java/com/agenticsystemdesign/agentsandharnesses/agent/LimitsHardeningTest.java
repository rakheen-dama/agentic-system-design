package com.agenticsystemdesign.agentsandharnesses.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.gateway.ToolCall;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

/** Hardening, not the lesson: small rules of the run limits, without Spring. The lesson's path is in src/test. */
class LimitsHardeningTest {

    @Test
    void theSameOutputUnderTwoArtifactIdsIsTheSameResult() {
        ToolCall run = ScriptedModel.call("run_tests", "{}");
        String first = "[A-12: 210 lines, 6100 chars. Call read_artifact with ref A-12 to see other lines.]\nFAIL x";
        String again = "[A-13: 210 lines, 6100 chars. Call read_artifact with ref A-13 to see other lines.]\nFAIL x";
        String other = "[A-14: 210 lines, 6100 chars. Call read_artifact with ref A-14 to see other lines.]\nPASS x";

        assertThat(RunLimits.key(run, first)).isEqualTo(RunLimits.key(run, again));
        assertThat(RunLimits.key(run, first)).isNotEqualTo(RunLimits.key(run, other));
    }

    @Test
    void aStopLaterInTheBatchWinsOverAnEarlierNudge() {
        var limits = new RunLimits(new AgentProperties(null, null, null, 0.5, null, null, null, null,
                new AgentProperties.Limits(20, Duration.ofMinutes(3), Duration.ofMinutes(4), 3, 5, 3, 1024),
                null, null, null, null, null, null, null, null));
        List<Message> log = new ArrayList<>();
        ToolCall nudgeMe = null;
        ToolCall stopMe = null;
        for (int i = 0; i < 5; i++) {
            ToolCall read = ScriptedModel.call("read_file", "{\"path\":\"src/shop/Money.java\"}");
            ToolCall search = ScriptedModel.call("search_code", "{\"query\":\"format\"}");
            List<ToolCall> turn = i < 3 ? List.of(read, search) : List.of(search); // read 3 times, search 5 times
            log.add(Message.assistant("", turn));
            turn.forEach(c -> log.add(Message.toolResult(c, "same result")));
            if (i == 2) {
                nudgeMe = read;
            }
            stopMe = search;
        }

        var verdict = limits.afterTools(log, List.of(nudgeMe, stopMe));

        assertThat(verdict).isInstanceOf(RunLimits.Verdict.Stop.class);
    }

    @Test
    void noModelCallStartsOnceTheDeadlineHasPassed() {
        assertThatThrownBy(() -> TimedCall.within(null, null, 0)).isInstanceOf(TimeoutException.class);
    }
}
