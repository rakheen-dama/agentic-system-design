package com.agenticsystemdesign.workflows;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.langchain4j.agentic.Agent;
import dev.langchain4j.agentic.AgenticServices;
import dev.langchain4j.guardrail.OutputGuardrail;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import dev.langchain4j.test.mock.MockChatModel;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GateTest {

    public interface Writer {
        @UserMessage("{{x}}")
        @Agent(outputKey = "text")
        String write(@V("x") String x);
    }

    /** The framework wraps what a gate throws, and gives a refusal without a result if a gate returns nothing. */
    @Test
    void aBugInAGateIsNoRefusal() {
        Gate<String> throwing = new Gate<>() {
            @Override
            protected Verdict<String> read(String reply, Map<String, Object> inputs) {
                throw new IllegalStateException("a bug of ours");
            }
        };
        Gate<String> forgetful = new Gate<>() {
            @Override
            protected Verdict<String> read(String reply, Map<String, Object> inputs) {
                return null;
            }
        };
        for (OutputGuardrail gate : List.of(throwing, forgetful)) {
            Throwable thrown = catchThrowable(() -> AgenticServices.agentBuilder(Writer.class)
                    .chatModel(MockChatModel.thatResponds("x")).outputGuardrails(gate).build().write("x"));
            assertThat(Failures.why(thrown)).isEmpty();
            assertThat(thrown).hasRootCauseInstanceOf(gate == throwing ? IllegalStateException.class
                    : NullPointerException.class);
        }
    }

    @Test
    void anExceptionThatNobodyExpectedHasNoReason() {
        assertThat(Failures.why(new RuntimeException(new ClassCastException("x")))).isEmpty();
    }
}
