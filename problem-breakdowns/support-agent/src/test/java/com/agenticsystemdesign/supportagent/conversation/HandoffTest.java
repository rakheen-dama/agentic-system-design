package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.cases.Owner;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.ActionUpdate;
import com.agenticsystemdesign.supportagent.gateway.ScriptedModel;
import com.agenticsystemdesign.supportagent.resolution.ActionStatus;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** Component 13, handoff and ownership, the workflow side: once a rep owns the case, the AI is out of it. */
class HandoffTest extends ConversationTestSupport {

    @Test
    void onceARepIsAssignedTheAiNeitherRepliesNorActs() {
        TestCustomer dana = newCustomer();
        String caseId = caseFor(dana, "m1");

        // The agent checks the coffee maker and issues a card; while it thinks about the mugs, Sam claims the case.
        model.toolCall("check_refund", checkArgs(dana, "O-1001", "I-1001-1"));
        issueTheLastCheck();
        model.enqueue(ScriptedModel.AGENT, request -> {
            commands.repClaim(request.caseId(), "rep-sam"); // lands between this step and the next
            return ScriptedModel.toolCalls(model.call("check_refund", checkArgs(dana, "O-1002", "I-1002-2")));
        });
        model.reply("This reply must never be saved.");
        long checksBefore = checks(dana);
        commands.postCustomerMessage(dana.id(), caseId, "m1", "Refund the coffee maker and the mugs, please.");
        awaitTurns(caseId, 1);

        assertThat(outcomeOfTurn(caseId, 1)).isEqualTo("REP_TOOK_OVER");
        assertThat(checks(dana) - checksBefore).isEqualTo(1); // the mugs' check never ran
        assertThat(events(caseId, EventType.AGENT_MESSAGE)).isEmpty();
        assertThat(cases.find(caseId).orElseThrow().owner()).isEqualTo(Owner.REP);
        assertThat(commands.control(caseId).owner()).isEqualTo(Owner.REP);
        assertThat(events(caseId, EventType.SYSTEM_NOTICE)).extracting(e -> e.payload().path("code").asString())
                .contains("REP_JOINED");

        // The customer writes while Sam owns the case: no agent call.
        int agentCalls = agentCalls(caseId).size();
        commands.postCustomerMessage(dana.id(), caseId, "m2", "Hello? Is anyone there?");
        await().during(Duration.ofMillis(800)).atMost(Duration.ofSeconds(5))
                .until(() -> agentCalls(caseId).size() == agentCalls);

        // Sam replies; only the owning rep may.
        commands.repReply(caseId, "rep-sam", "r1", "Hi Dana, I'm Sam. I'm looking at your refund now.");
        assertThat(events(caseId, EventType.REP_MESSAGE)).singleElement()
                .satisfies(e -> assertThat(e.payload().path("rep_id").asString()).isEqualTo("rep-sam"));
        assertThatThrownBy(() -> commands.repReply(caseId, "rep-kim", "r2", "Hi!"))
                .isInstanceOf(CaseCommandRefused.class).hasMessageContaining("only the rep who owns the case");

        // Dana confirms the AI's card while Sam owns the case: the refund waits for Sam (the service's status says so)...
        var card = events(caseId, EventType.ACTION_UPDATED).getFirst().payload();
        String actionId = card.path("action_id").asString();
        ActionUpdate confirmed = commands.confirm(dana.id(), caseId, actionId, card.path("binding_hash").asString(),
                true);
        assertThat(confirmed.status()).isEqualTo("AWAITING_REP_APPROVAL");
        assertThat(commands.control(caseId).actionsInFlight()).isEmpty();
        await().during(Duration.ofMillis(800)).atMost(Duration.ofSeconds(5))
                .until(() -> refunded(dana, "O-1001", "I-1001-1").signum() == 0);

        // ...until Sam approves it. Then it goes through once, and still no AI turn runs.
        commands.repDecide(caseId, "rep-sam", actionId, true, "Damage confirmed by the carrier note.");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> resolution.view(actionId).status() == ActionStatus.SUCCEEDED);
        assertThat(refunded(dana, "O-1001", "I-1001-1")).isEqualByComparingTo(new BigDecimal("49.99"));
        assertThat(agentCalls(caseId)).hasSize(agentCalls);
        assertThat(commands.control(caseId).turns()).isEqualTo(1);
    }
}
