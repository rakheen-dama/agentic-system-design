package com.agenticsystemdesign.personalassistant.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.personalassistant.gateway.ScriptedModel;
import com.agenticsystemdesign.personalassistant.support.AgentTestSupport;
import com.agenticsystemdesign.personalassistant.task.TaskStatus;
import com.agenticsystemdesign.personalassistant.world.Persona;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Component 3, the conversation and its router. One conversation, several tasks: each message goes to the task it
 * belongs to, and when that isn't clear the assistant asks instead of guessing.
 */
class RouterTest extends AgentTestSupport {

    @Test
    void aFollowUpContinuesItsTaskAndAnAmbiguousOneAsksFirst() {
        Persona maya = newUser();
        String user = maya.userId();
        model.toolCallWhen("Find a dinner spot for Friday", "ask_user", "{\"question\": \"Italian or steak?\"}");
        model.toolCallWhen("Find flights to Lisbon", "ask_user", "{\"question\": \"Which dates?\"}");

        // Two tasks, both waiting on Maya. The first message had no task to continue: no router call at all.
        String dinner = post(maya, "Find a dinner spot for Friday");
        awaitStatus(maya, dinner, TaskStatus.WAITING_USER);
        assertThat(model.received(ScriptedModel.ROUTER)).isEmpty();
        model.json(ScriptedModel.ROUTER, "{\"choice\": \"NEW\", \"goal\": \"Flights to Lisbon\"}");
        String flight = post(maya, "Find flights to Lisbon in January");
        awaitStatus(maya, flight, TaskStatus.WAITING_USER);
        assertThat(tasks.of(cellOf(maya)).find(flight).orElseThrow().goal()).isEqualTo("Flights to Lisbon");

        // The flight task just asked "Which dates?": the reply right after it is checked against that question with
        // one yes/no call (a decision a small model gets right), and goes back to the task that asked.
        int routerCalls = model.received(ScriptedModel.ROUTER).size();
        model.json(ScriptedModel.ANSWER_CHECK, "{\"answers\": true}");
        conversations.post(user, "January 12 to 19");
        await().atMost(Duration.ofSeconds(20)).until(() -> userMessages(maya, flight).contains("January 12 to 19"));
        assertThat(text(model.received(ScriptedModel.ANSWER_CHECK).getLast())).contains("Which dates?",
                "January 12 to 19");
        assertThat(model.received(ScriptedModel.ROUTER)).hasSize(routerCalls);

        // A follow-up that says which task it is about goes there. The router was shown both tasks, each as its id
        // and goal, and answers with the one it means (constrained to the listed choices).
        model.when("Let's go with the Italian place", ScriptedModel.ROUTER,
                r -> ScriptedModel.text("{\"choice\": \"" + dinner + " (Find a dinner spot for Friday)\"}"));
        conversations.post(user, "Let's go with the Italian place");
        await().atMost(Duration.ofSeconds(20))
                .until(() -> userMessages(maya, dinner).contains("Let's go with the Italian place"));
        assertThat(text(model.received(ScriptedModel.ROUTER).getLast()))
                .contains(dinner + " (Find a dinner spot for Friday)", flight + " (Flights to Lisbon)");
        assertThat(model.received(ScriptedModel.ROUTER).getLast().responseSchema().toString())
                .contains(dinner + " (Find a dinner spot for Friday)", "NEW", "CLARIFY");

        // "Make it Saturday" could be either. The router's answer names no task it was offered, so the assistant
        // asks, offering both.
        model.when("make it Saturday", ScriptedModel.ROUTER, r -> ScriptedModel.text("{\"choice\": \"t-unknown\"}"));
        conversations.post(user, "Actually, make it Saturday");
        await().atMost(Duration.ofSeconds(20)).until(() -> !events(maya, EventType.CLARIFY).isEmpty());
        JsonNode clarify = events(maya, EventType.CLARIFY).getFirst().payload();
        assertThat(clarify.path("candidates").valueStream().map(c -> c.path("taskId").asString()))
                .containsExactlyInAnyOrder(dinner, flight);
        assertThat(clarify.path("question").asString()).contains("Find a dinner spot for Friday", "Flights to Lisbon");

        // The answer resolves against the question's candidates; both messages then reach the dinner task.
        model.when("New message: dinner", ScriptedModel.ROUTER,
                r -> ScriptedModel.text("{\"choice\": \"" + dinner + "\"}"));
        conversations.post(user, "dinner");
        await().atMost(Duration.ofSeconds(20)).until(() -> userMessages(maya, dinner).contains("dinner"));
        assertThat(userMessages(maya, dinner)).containsSubsequence("Find a dinner spot for Friday",
                "Let's go with the Italian place", "Actually, make it Saturday", "dinner");
        assertThat(text(model.received(ScriptedModel.ROUTER).getLast())).contains("make it Saturday");

        // The flight task got none of it.
        assertThat(userMessages(maya, flight)).containsExactly("Find flights to Lisbon in January", "January 12 to 19");
    }
}
