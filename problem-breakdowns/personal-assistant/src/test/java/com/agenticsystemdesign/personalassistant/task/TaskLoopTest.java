package com.agenticsystemdesign.personalassistant.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.personalassistant.broker.ActionStatus;
import com.agenticsystemdesign.personalassistant.broker.ActionView;
import com.agenticsystemdesign.personalassistant.broker.ApprovalConflictException;
import com.agenticsystemdesign.personalassistant.conversation.EventType;
import com.agenticsystemdesign.personalassistant.gateway.Message;
import com.agenticsystemdesign.personalassistant.gateway.ModelException;
import com.agenticsystemdesign.personalassistant.gateway.ScriptedModel;
import com.agenticsystemdesign.personalassistant.support.AgentTestSupport;
import com.agenticsystemdesign.personalassistant.world.Persona;
import java.time.Duration;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/**
 * Component 4, the task loop: model, tools, model, until an answer, a question for the user, a card to approve, or a
 * limit. The harness owns the loop: it checks every call, keeps the user's latest word ahead of stale work, and stops a
 * run that goes nowhere.
 */
class TaskLoopTest extends AgentTestSupport {

    private static final String FRIDAY = "{\"start\": \"2026-12-18T00:00:00Z\", \"end\": \"2026-12-19T00:00:00Z\"}";

    @Test
    void theLoopUsesToolsUntilDoneAndStopsAtItsLimits() {
        Persona maya = newUser();

        // A tool, then the answer. The user saw a progress line written by the harness, not the raw call.
        model.toolCallWhen("What's on my calendar on Friday?", Tools.GET_CALENDAR_EVENTS, FRIDAY);
        model.replyWhen("Work drinks: 2026-12-18T17:30", "On Friday you have work drinks from 17:30 to 19:00.");
        String calendar = post(maya, "What's on my calendar on Friday?");
        awaitStatus(maya, calendar, TaskStatus.DONE);
        assertThat(history(maya, calendar)).extracting(Message::role).containsExactly(Message.Role.USER,
                Message.Role.ASSISTANT, Message.Role.TOOL, Message.Role.ASSISTANT);
        assertThat(history(maya, calendar).get(2).content()).contains("Work drinks: 2026-12-18T17:30:00Z");
        assertThat(events(maya, EventType.PROGRESS)).extracting(e -> e.payload().path("text").asString())
                .containsExactly("Checking your calendar");

        // Garbled calls come back to the model as errors it can fix: first the provider couldn't parse the call,
        // then the arguments weren't JSON. Two failures in a row stay under the repair limit (3).
        model.json(ScriptedModel.ROUTER, "{\"choice\": \"NEW\"}");
        model.when("When is Rui busy on Friday?", ScriptedModel.AGENT, r -> {
            throw ModelException.malformedToolCall("XML syntax error on line 1");
        });
        model.toolCallWhen("could not be read", Tools.CHECK_AVAILABILITY, "{\"person\": \"Rui\", \"start\": 2026-12-18");
        model.toolCallWhen("are not a JSON object", Tools.CHECK_AVAILABILITY,
                "{\"person\": \"Rui\", \"start\": \"2026-12-18T00:00:00Z\", \"end\": \"2026-12-19T00:00:00Z\"}");
        model.replyWhen("busy 2026-12-18T17:00", "Rui is busy from 17:00 to 19:00 on Friday.");
        String rui = post(maya, "When is Rui busy on Friday?");
        awaitStatus(maya, rui, TaskStatus.DONE);
        assertThat(history(maya, rui)).filteredOn(m -> m.role() == Message.Role.TOOL).extracting(Message::content)
                .satisfiesExactly(
                        garbled -> assertThat(garbled).startsWith("The arguments for 'check_availability' are not"),
                        fixed -> assertThat(fixed).contains("busy 2026-12-18T17:00:00Z to 2026-12-18T19:00:00Z"));
        assertThat(agentCalls(rui)).hasSize(4);

        // A model that keeps calling tools is stopped at max-steps (12); the harness tells the user and waits.
        model.json(ScriptedModel.ROUTER, "{\"choice\": \"NEW\"}");
        for (int i = 0; i < 12; i++) {
            model.toolCallWhen("Keep checking my calendar", Tools.GET_CALENDAR_EVENTS, FRIDAY);
        }
        String runaway = post(maya, "Keep checking my calendar");
        awaitStatus(maya, runaway, TaskStatus.WAITING_USER);
        assertThat(agentCalls(runaway)).hasSize(12);
        assertThat(events(maya, EventType.ASSISTANT_MESSAGE)).last()
                .satisfies(e -> assertThat(e.payload().path("text").asString())
                        .startsWith("I stopped working on this for now: it took more steps"));
    }

    @Test
    void changingTheDateWhileABookingWaitsVoidsItsApproval() {
        Persona maya = newUser();
        String user = maya.userId();
        String book = "https://trattoria-verde.example/book?day=";

        // The booking form is submitted: the broker holds it as an action awaiting Maya's approval.
        model.toolCallWhen("Book Trattoria Verde for Friday", Tools.BROWSER_OPEN,
                "{\"url\": \"" + book + "2026-12-18\"}");
        model.toolCallWhen("Book Trattoria Verde for Friday", Tools.BROWSER_CLICK, "{\"element\": 6}");
        String dinner = post(maya, "Book Trattoria Verde for Friday at 19:30 for two");
        awaitStatus(maya, dinner, TaskStatus.WAITING_APPROVAL);
        ActionView friday = broker.open(user).getFirst();
        assertThat(friday.paramsJson()).contains("\"field.day\": \"2026-12-18\"", "\"field.time\": \"19:30\"");
        assertThat(events(maya, EventType.APPROVAL_REQUESTED)).extracting(e -> e.payload().path("actionId").asString())
                .containsExactly(friday.actionId());

        // Maya changes the date while the card waits. The task voids the action before it asks the model again...
        model.when("make it Saturday", ScriptedModel.ROUTER,
                r -> ScriptedModel.text("{\"choice\": \"" + dinner + "\"}"));
        model.toolCallWhen("make it Saturday", Tools.BROWSER_OPEN, "{\"url\": \"" + book + "2026-12-19\"}");
        model.toolCallWhen("make it Saturday", Tools.BROWSER_CLICK, "{\"element\": 6}");
        conversations.post(user, "Actually, make it Saturday");
        await().atMost(Duration.ofSeconds(20)).until(() -> broker.open(user).stream()
                .anyMatch(a -> a.paramsJson().contains("2026-12-19")));
        assertThat(broker.get(user, friday.actionId()).status()).isEqualTo(ActionStatus.VOIDED);
        var firstCallAfterTheChange = agentCalls(dinner).stream()
                .filter(r -> text(r).contains("make it Saturday")).findFirst().orElseThrow();
        assertThat(firstCallAfterTheChange.messages()).anyMatch(m -> m.role() == Message.Role.TOOL
                && m.content().equals("Voided: the user changed the request."));

        // ...so the old card can no longer be approved, and the only open card is Saturday's.
        assertThatThrownBy(() -> broker.decide(user, friday.actionId(), true, friday.bindingHash()))
                .isInstanceOf(ApprovalConflictException.class);
        ActionView saturday = broker.open(user).getFirst();
        assertThat(broker.open(user)).hasSize(1);

        // Maya approves Saturday's card on her own channel (what POST /approvals/{id} does): the task runs it.
        model.replyWhen("Done: ", "Booked: Trattoria Verde, Saturday, for two.");
        broker.decide(user, saturday.actionId(), true, saturday.bindingHash());
        client.newWorkflowStub(TaskWorkflow.class, TaskWorkflow.id(dinner)).actionDecided(saturday.actionId());
        awaitStatus(maya, dinner, TaskStatus.DONE);
        assertThat(world.bookingsOf(maya.email())).singleElement()
                .satisfies(b -> assertThat(b.day()).isEqualTo(LocalDate.parse("2026-12-19")));
    }
}
