package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.gateway.ModelRequest;
import com.agenticsystemdesign.supportagent.gateway.ScriptedModel;
import com.agenticsystemdesign.supportagent.gateway.ToolDefinition;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Component 4, the router: it saves money on ordinary questions, and can't cost safety (the cheap route can't act). */
class RouterTest extends ConversationTestSupport {

    @Test
    void theCheapRouteCannotTakeAnAction() {
        TestCustomer dana = newCustomer();
        String caseId = caseFor(dana, "m1");

        // The router calls a refund request a tracking question; the model then asks for a refund check anyway.
        model.json(ScriptedModel.ROUTER, "{\"route\":\"CHEAP\",\"reason\":\"a tracking question\"}");
        model.toolCall("check_refund", checkArgs(dana, "O-1001", "I-1001-1"));
        model.reply("I can tell you where it is, but I can't start a refund here.");
        int checksBefore = resolution.checks();
        commands.postCustomerMessage(dana.id(), caseId, "m1", "Where's my coffee maker? It came broken, refund it.");
        awaitTurns(caseId, 1);

        ModelRequest cheap = agentCalls(caseId).getFirst();
        assertThat(cheap.tools()).extracting(ToolDefinition::name)
                .containsExactly("search_policy", "get_order", "handoff"); // no write tool was even offered
        assertThat(cheap.think()).isFalse();
        assertThat(events(caseId, EventType.TOOL_RESULT)).singleElement().satisfies(e -> {
            assertThat(e.payload().path("status").asString()).isEqualTo("REFUSED");
            assertThat(e.payload().path("content").asString()).contains("not available");
        });
        assertThat(resolution.checks()).isEqualTo(checksBefore); // nothing was checked
        assertThat(routeOfTurn(caseId, 1)).isEqualTo("CHEAP");

        // On the strong route the check and the card happen.
        model.toolCall("check_refund", checkArgs(dana, "O-1001", "I-1001-1"));
        issueTheLastCheck();
        model.reply("Please confirm the refund card.");
        commands.postCustomerMessage(dana.id(), caseId, "m2", "Please refund the coffee maker.");
        awaitTurns(caseId, 2);
        assertThat(routeOfTurn(caseId, 2)).isEqualTo("STRONG");

        // With a refund in progress the route is STRONG whatever the router would say: it isn't even asked.
        int routerCalls = model.received(ScriptedModel.ROUTER).size();
        model.json(ScriptedModel.ROUTER, "{\"route\":\"CHEAP\",\"reason\":\"a status question\"}");
        model.reply("Your refund is waiting for you to confirm the card.");
        commands.postCustomerMessage(dana.id(), caseId, "m3", "So what happens now?");
        awaitTurns(caseId, 3);
        assertThat(routeOfTurn(caseId, 3)).isEqualTo("STRONG");
        assertThat(model.received(ScriptedModel.ROUTER)).hasSize(routerCalls);
        assertThat(agentCalls(caseId).getLast().tools()).extracting(ToolDefinition::name)
                .contains("check_refund", "issue_refund");
    }

    private String routeOfTurn(String caseId, int turn) {
        return events(caseId, EventType.TURN_ENDED).get(turn - 1).payload().path("route").asString();
    }
}
