package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.cases.Owner;
import com.agenticsystemdesign.supportagent.gateway.Message;
import com.agenticsystemdesign.supportagent.gateway.ModelException;
import com.agenticsystemdesign.supportagent.gateway.ModelRequest;
import com.agenticsystemdesign.supportagent.handoff.QueueStatus;
import com.agenticsystemdesign.supportagent.handoff.SupportPlatform;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Component 6, the agent loop and its tool gate: a mistake goes back to the model to fix; a loop that goes nowhere is
 * stopped by the harness and handed to a person (limits from agent.case: 8 steps, 3 repairs, nudge at 2 repeats, stop
 * at 4).
 */
class AgentLoopTest extends ConversationTestSupport {

    @Autowired SupportPlatform platform;

    @Test
    void aGarbledToolCallGoesBackToTheModelAndTheLoopStopsAtItsLimits() {
        TestCustomer dana = newCustomer();
        String caseId = caseFor(dana, "m1");

        // Arguments that aren't JSON: an ERROR result the model reads on its next step.
        model.toolCall("get_order", "{\"order_id\": \"" + dana.order("O-1001"));
        model.reply("Sorry, which order do you mean?");
        commands.postCustomerMessage(dana.id(), caseId, "m1", "Where is my order?");
        awaitTurns(caseId, 1);
        assertThat(events(caseId, EventType.TOOL_RESULT)).singleElement()
                .satisfies(e -> assertThat(e.payload().path("status").asString()).isEqualTo("ERROR"));
        assertThat(agentCalls(caseId).get(1).messages()).filteredOn(m -> m.role() == Message.Role.TOOL)
                .singleElement().extracting(Message::content).asString().contains("not a JSON object");

        // A call the provider couldn't parse at all: the next step gets a harness note instead.
        model.failure(ModelException.malformedToolCall("XML syntax error on line 1"));
        model.reply("Could you tell me the item?");
        commands.postCustomerMessage(dana.id(), caseId, "m2", "The coffee maker.");
        awaitTurns(caseId, 2);
        assertThat(outcomeOfTurn(caseId, 2)).isEqualTo("REPLIED");
        assertThat(last(agentCalls(caseId).get(3))).contains("could not be read", "XML syntax error on line 1");

        // Three failures in a row (the repair limit): the harness hands the case to a person.
        for (int i = 0; i < 3; i++) {
            model.failure(ModelException.malformedToolCall("XML syntax error on line " + i));
        }
        commands.postCustomerMessage(dana.id(), caseId, "m3", "Hello?");
        awaitTurns(caseId, 3);
        assertThat(outcomeOfTurn(caseId, 3)).isEqualTo("REPAIR_LIMIT");
        assertHandedOffByTheHarness(caseId);

        // A turn that never answers stops at the step limit (8 model calls) and is handed off too.
        TestCustomer lee = newCustomer();
        String other = caseFor(lee, "m1");
        for (int i = 1; i <= 8; i++) {
            model.toolCall("search_policy", "{\"query\":\"damage rule " + i + "\"}");
        }
        commands.postCustomerMessage(lee.id(), other, "m1", "My kettle is dented.");
        awaitTurns(other, 1);
        assertThat(outcomeOfTurn(other, 1)).isEqualTo("STEP_LIMIT");
        assertThat(agentCalls(other)).hasSize(8);
        assertHandedOffByTheHarness(other);
    }

    @Test
    void anAgentThatRepeatsItselfIsNudgedThenHandedToAPerson() {
        TestCustomer dana = newCustomer();
        String caseId = caseFor(dana, "m1");
        for (int i = 0; i < 4; i++) {
            model.toolCall("search_policy", i % 2 == 0 ? "{\"query\":\"damaged coffee maker\"}"
                    : "{ \"query\" : \"damaged coffee maker\" }"); // the same request, however it is spaced
        }
        int searchesBefore = policySearch.searches();
        commands.postCustomerMessage(dana.id(), caseId, "m1", "My coffee maker arrived broken.");
        awaitTurns(caseId, 1);

        List<ModelRequest> calls = agentCalls(caseId);
        assertThat(calls).hasSize(4);
        assertThat(last(calls.get(1))).doesNotContain("same arguments");
        assertThat(last(calls.get(2))).contains("same arguments", "ask the customer for the missing detail");

        // The fourth identical call isn't run: the harness hands off instead.
        assertThat(outcomeOfTurn(caseId, 1)).isEqualTo("REPEATING");
        assertThat(policySearch.searches() - searchesBefore).isEqualTo(3);
        assertThat(events(caseId, EventType.TOOL_RESULT).stream().map(e -> e.payload().path("status").asString()))
                .containsExactly("OK", "OK", "OK", "REFUSED", "OK"); // the last: the harness's own handoff
        assertHandedOffByTheHarness(caseId);
    }

    /** Owner QUEUED, a ticket with the harness's summary, and a queue notice the harness wrote (no invented time). */
    private void assertHandedOffByTheHarness(String caseId) {
        assertThat(cases.find(caseId).orElseThrow().owner()).isEqualTo(Owner.QUEUED);
        QueueStatus queued = platform.status(caseId).orElseThrow();
        assertThat(platform.queue()).filteredOn(t -> t.caseId().equals(caseId)).singleElement()
                .satisfies(t -> assertThat(t.summary()).startsWith("Stopped by the harness"));
        List<CaseEvent> notices = events(caseId, EventType.SYSTEM_NOTICE);
        assertThat(notices).isNotEmpty();
        String notice = notices.getLast().payload().path("text").asString();
        assertThat(notice).contains("in the queue for a support specialist");
        if (queued.waitEstimate() == null) {
            assertThat(notice).contains("There's no reliable wait estimate right now");
        }
    }
}
