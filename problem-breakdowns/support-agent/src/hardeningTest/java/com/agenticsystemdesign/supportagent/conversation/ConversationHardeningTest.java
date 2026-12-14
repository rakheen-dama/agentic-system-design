package com.agenticsystemdesign.supportagent.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.gateway.ScriptedModel;
import com.agenticsystemdesign.supportagent.resolution.ActionView;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Regression guards for review findings on the case workflow and the agent loop. */
class ConversationHardeningTest extends ConversationTestSupport {

    @Test
    void aRepeatedDeclineQueuesOneTurn() {
        TestCustomer dana = newCustomer();
        String caseId = caseFor(dana, "m1");
        model.toolCall("check_refund", checkArgs(dana, "O-1001", "I-1001-1"));
        issueTheLastCheck();
        model.reply("Please confirm the refund card.");
        commands.postCustomerMessage(dana.id(), caseId, "m1", "My coffee maker arrived broken. Refund it.");
        awaitTurns(caseId, 1);
        ActionView card = resolution.forCase(caseId).getFirst();

        model.reply("All right, I won't send it. What would you like instead?");
        model.reply("This second reply must never be asked for.");
        commands.confirm(dana.id(), caseId, card.actionId(), card.bindingHash(), false);
        commands.confirm(dana.id(), caseId, card.actionId(), null, false); // a double click (no hash needed to decline)
        awaitTurns(caseId, 2);
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(5))
                .until(() -> events(caseId, EventType.TURN_ENDED).size() == 2);
        assertThat(events(caseId, EventType.AGENT_MESSAGE)).hasSize(2);
    }

    @Test
    void callsAfterAHandoffInTheSameStepAreReadOnly() {
        TestCustomer dana = newCustomer();
        String caseId = caseFor(dana, "m1");
        model.enqueue(ScriptedModel.AGENT, request -> ScriptedModel.toolCalls(
                model.call("handoff", "{\"reason\":\"CUSTOMER_ASKED\",\"summary\":\"Wants a person.\"}"),
                model.call("check_refund", checkArgs(dana, "O-1001", "I-1001-1"))));
        model.reply("A specialist will pick this up.");
        long checksBefore = checks(dana);
        commands.postCustomerMessage(dana.id(), caseId, "m1", "Get me a person, and refund my coffee maker.");
        awaitTurns(caseId, 1);

        // The handoff made the case QUEUED: the check that came after it in the same step was refused.
        assertThat(events(caseId, EventType.TOOL_RESULT)).extracting(e -> e.payload().path("tool").asString() + " "
                + e.payload().path("status").asString()).containsExactly("handoff OK", "check_refund REFUSED");
        assertThat(checks(dana)).isEqualTo(checksBefore);
    }

    @Test
    void aRefundConfirmedDuringATurnAndHeldByAClaimIsSentOnceTheRepApproves() {
        TestCustomer dana = newCustomer();
        String caseId = caseFor(dana, "m1");
        model.toolCall("check_refund", checkArgs(dana, "O-1001", "I-1001-1"));
        issueTheLastCheck();
        model.reply("Please confirm the refund card.");
        commands.postCustomerMessage(dana.id(), caseId, "m1", "My coffee maker arrived broken. Refund it.");
        awaitTurns(caseId, 1);
        ActionView card = resolution.forCase(caseId).getFirst();

        // During the next turn: Dana confirms (the refund queues behind the turn), then Sam claims the case.
        model.enqueue(ScriptedModel.AGENT, request -> {
            commands.confirm(dana.id(), caseId, card.actionId(), card.bindingHash(), true);
            commands.repClaim(caseId, "rep-sam");
            return ScriptedModel.text("This reply is dropped: a rep owns the case.");
        });
        commands.postCustomerMessage(dana.id(), caseId, "m2", "Done, I confirmed it.");
        awaitTurns(caseId, 2);
        assertThat(resolution.view(card.actionId()).status())
                .isEqualTo(com.agenticsystemdesign.supportagent.resolution.ActionStatus.AWAITING_REP_APPROVAL);
        assertThat(refunded(dana, "O-1001", "I-1001-1")).isZero();

        // Sam approves: the held refund is sent, once.
        commands.repDecide(caseId, "rep-sam", card.actionId(), true, "ok");
        await().atMost(Duration.ofSeconds(15)).until(() -> resolution.view(card.actionId()).status()
                == com.agenticsystemdesign.supportagent.resolution.ActionStatus.SUCCEEDED);
        assertThat(refunded(dana, "O-1001", "I-1001-1")).isEqualByComparingTo("49.99");
    }
}
