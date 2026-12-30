package com.agenticsystemdesign.workflows.web;

import static com.agenticsystemdesign.workflows.Meters.meter;
import static com.agenticsystemdesign.workflows.Meters.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.workflows.web.BrokenServer.Fault;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.test.mock.MockChatModel;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;

/** The demo's faults are the ones it says, and only for one section. */
class BrokenServerTest {

    @Test
    @Timeout(value = 30, threadMode = ThreadMode.SEPARATE_THREAD)
    void itFailsOrHangsForItsSectionAndAnswersForTheOthers() {
        for (Fault fault : Fault.values()) {
            ChatModel broken = new BrokenServer(MockChatModel.thatResponds("fine").thenRepeats(), fault);
            var agent = meter(broken, run(), Duration.ofMillis(fault == Fault.HANGS ? 300 : 30_000)).as("a", 10, 0.0);
            assertThatThrownBy(() -> agent.chat(BrokenServer.SECTION)).hasMessage(fault == Fault.HANGS
                    ? "TIMED_OUT (after 300 ms)" : "SERVER_ERROR (InternalServerException)");
            assertThat(meter(broken, run()).as("a", 10, 0.0).chat("## Fees")).isEqualTo("fine");
        }
    }
}
