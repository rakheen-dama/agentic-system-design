package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.cases.LiveStream;
import com.agenticsystemdesign.supportagent.cases.Owner;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.AgentStep;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.AgentStepRequest;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.MessageAck;
import com.agenticsystemdesign.supportagent.gateway.Message;
import com.agenticsystemdesign.supportagent.gateway.ModelRequest;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

/** Component 2, the case workflow: one turn per saved message, rebuilt from saved events for the next call. */
class CaseWorkflowTest extends ConversationTestSupport {

    @Test
    void eachMessageGetsOneTurnAndTheReplyIsSavedForTheNextCall() {
        TestCustomer dana = newCustomer();
        String caseId = caseFor(dana, "m1");
        List<String> deltas = new CopyOnWriteArrayList<>();
        LiveStream.Subscription subscription = live().subscribe(caseId, collecting(deltas));
        try {
            model.reply("Your Brewline coffee maker was delivered yesterday.");

            // A retried post (same client message id) is the same message: one event, one turn.
            MessageAck first = commands.postCustomerMessage(dana.id(), null, "m1", "Has my coffee maker arrived?");
            MessageAck retried = commands.postCustomerMessage(dana.id(), null, "m1", "Has my coffee maker arrived?");
            assertThat(retried).isEqualTo(first);
            assertThat(first.caseId()).isEqualTo(caseId);

            awaitTurns(caseId, 1);
            await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(5))
                    .until(() -> events(caseId, EventType.TURN_ENDED).size() == 1);
            assertThat(events(caseId, EventType.CUSTOMER_MESSAGE)).hasSize(1);
            assertThat(agentCalls(caseId)).hasSize(1);

            // The reply is saved as an event, and was streamed word by word while it was written.
            assertThat(events(caseId, EventType.AGENT_MESSAGE)).singleElement()
                    .satisfies(e -> assertThat(e.payload().path("text").asString())
                            .isEqualTo("Your Brewline coffee maker was delivered yesterday."));
            assertThat(String.join("", deltas)).isEqualTo("Your Brewline coffee maker was delivered yesterday.");
        } finally {
            subscription.close();
        }

        // The next call rebuilds the conversation from saved events, after the preloaded orders and past case.
        model.reply("The Ridge burr grinder from your bundle order was delivered 15 days ago.");
        commands.postCustomerMessage(dana.id(), caseId, "m2", "And the grinder?");
        awaitTurns(caseId, 2);
        ModelRequest second = agentCalls(caseId).get(1);
        assertThat(second.messages()).extracting(Message::role, Message::content).containsSubsequence(
                tuple(Message.Role.USER, "Has my coffee maker arrived?"),
                tuple(Message.Role.ASSISTANT,
                        "Your Brewline coffee maker was delivered yesterday."),
                tuple(Message.Role.USER, "And the grinder?"));
        assertThat(system(second))
                .contains(dana.order("O-1001"), dana.item("I-1001-1") + " Brewline 12-cup coffee maker ($49.99 paid)")
                .contains("Two-slice toaster", "INELIGIBLE"); // the past case, from another chat

        // Resume from the last saved step: asking for a saved (turn, step) again returns it without a model call.
        AgentStep again = activities.agentStep(new AgentStepRequest(caseId, dana.id(), 1, 1, Route.STRONG, Owner.AI,
                ToolGate.offered(Route.STRONG, Owner.AI), List.of()));
        assertThat(again.text()).isEqualTo("Your Brewline coffee maker was delivered yesterday.");
        assertThat(agentCalls(caseId)).hasSize(2);
    }

    private LiveStream live() {
        return web.getBean(LiveStream.class);
    }

    private static LiveStream.Listener collecting(List<String> deltas) {
        return new LiveStream.Listener() {
            @Override
            public void delta(int turn, String text) {
                deltas.add(text);
            }

            @Override
            public void deltaReset(int turn) {
                deltas.clear();
            }

            @Override
            public void committed(long seq) {
            }
        };
    }
}
