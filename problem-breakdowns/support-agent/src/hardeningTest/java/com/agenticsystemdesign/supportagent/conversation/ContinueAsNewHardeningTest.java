package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.MessageAck;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Continue-as-new carries the case's state: turn numbers keep counting (they are in every dedupe key), and a retried
 * post of a message from before the boundary still queues nothing.
 */
@TestPropertySource(properties = "agent.case.continue-as-new-after=2")
class ContinueAsNewHardeningTest extends ConversationTestSupport {

    @Test
    void stateSurvivesContinueAsNew() {
        TestCustomer dana = newCustomer();
        String caseId = caseFor(dana, "m1");
        post(dana, caseId, "m1");
        awaitTurns(caseId, 1);
        String firstRun = currentRun(caseId);
        MessageAck second = post(dana, caseId, "m2");
        awaitTurns(caseId, 2);
        await().atMost(Duration.ofSeconds(10)).until(() -> !currentRun(caseId).equals(firstRun));

        // A retry of a message the first run saw: same seq, no turn.
        assertThat(post(dana, caseId, "m2")).isEqualTo(second);
        post(dana, caseId, "m3");
        awaitTurns(caseId, 3);
        await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(5))
                .until(() -> events(caseId, EventType.TURN_ENDED).size() == 3);
        assertThat(events(caseId, EventType.TURN_ENDED)).extracting(e -> e.payload().path("turn").asInt())
                .containsExactly(1, 2, 3);
        assertThat(events(caseId, EventType.AGENT_MESSAGE)).hasSize(3);
        assertThat(commands.control(caseId).turns()).isEqualTo(3);
    }

    /** Each turn answers with the scripted model's default reply. */
    private MessageAck post(TestCustomer dana, String caseId, String messageId) {
        return commands.postCustomerMessage(dana.id(), caseId, messageId, "Message " + messageId);
    }

    private String currentRun(String caseId) {
        return client.newUntypedWorkflowStub(CaseWorkflow.workflowId(caseId)).describe().getExecution().getRunId();
    }
}
