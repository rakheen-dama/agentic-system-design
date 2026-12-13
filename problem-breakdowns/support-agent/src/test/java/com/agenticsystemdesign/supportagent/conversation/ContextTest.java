package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.gateway.ModelRequest;
import com.agenticsystemdesign.supportagent.gateway.ScriptedModel;
import com.agenticsystemdesign.supportagent.gateway.TokenEstimator;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Component 5, context assembly and compaction: the block window (compact past 3,000 estimated tokens, keep about
 * 1,500 verbatim), the state record, and live action status read from the Resolution Service every call.
 */
class ContextTest extends ConversationTestSupport {

    private static final String DAMAGE = "The carton was crushed on one corner and the glass carafe rattled when I "
            + "lifted it out of the box. ";
    private static final String WAITING = "I have been waiting all week for this machine and I was looking forward "
            + "to my first pot of coffee. ";
    private static final String KEEPING = "I also bought a grinder and a set of mugs in another order and I am "
            + "keeping those, they are fine. ";

    @Test
    void compactionKeepsTheCustomersConstraintAndTheLiveRefundStatus() {
        TestCustomer dana = newCustomer();
        String caseId = caseFor(dana, "m1");
        String first = "Please refund only the coffee maker, nothing else. " + repeat(DAMAGE, 950);
        String second = repeat(WAITING, 950);
        String third = repeat(KEEPING, 950);

        // Turn 1: the agent checks the coffee maker and puts a refund card in front of Dana.
        model.toolCall("check_refund", checkArgs(dana, "O-1001", "I-1001-1"));
        issueTheLastCheck();
        model.reply("I've set up a $49.99 refund for the coffee maker: please confirm the card.");
        commands.postCustomerMessage(dana.id(), caseId, "m1", first);
        awaitTurns(caseId, 1);
        String actionId = resolution.forCase(caseId).getFirst().actionId();

        model.reply("I understand, that's disappointing.");
        commands.postCustomerMessage(dana.id(), caseId, "m2", second);
        awaitTurns(caseId, 2);
        assertThat(events(caseId, EventType.CONTEXT_COMPACTED)).isEmpty(); // still under compact-at

        // Turn 3: the history is past compact-at, so the oldest block (turns 1 and 2) is folded into the record.
        model.json(ScriptedModel.COMPACTION, """
                {"items_in_question":["Brewline 12-cup coffee maker (%s)"],
                 "customer_constraints":["Refund only the coffee maker, nothing else"],
                 "verified_facts":["Refund %s for $49.99 is waiting for the customer's confirmation"],
                 "open_questions":[]}""".formatted(dana.item("I-1001-1"), actionId));
        model.reply("Noted: you're keeping the grinder and the mugs.");
        commands.postCustomerMessage(dana.id(), caseId, "m3", third);
        awaitTurns(caseId, 3);

        ModelRequest compaction = model.received(ScriptedModel.COMPACTION).getLast();
        assertThat(last(compaction)).contains("Please refund only the coffee maker", "carafe rattled",
                "Assistant called check_refund", "please confirm the card", "looking forward");
        CaseEvent compacted = events(caseId, EventType.CONTEXT_COMPACTED).getFirst();
        long thirdMessageSeq = events(caseId, EventType.CUSTOMER_MESSAGE).getLast().seq();
        assertThat(compacted.payload().path("through_seq").asLong()).isEqualTo(thirdMessageSeq - 1);

        ModelRequest turn2 = callOfTurn(caseId, 2);
        ModelRequest turn3 = callOfTurn(caseId, 3);
        assertThat(system(turn3)).contains("Refund only the coffee maker, nothing else");
        assertThat(everything(turn3)).doesNotContain("carafe rattled", "looking forward").contains("keeping those");
        assertThat(system(turn3)).isNotEqualTo(system(turn2));

        // Dana confirms; the refund goes through and the workflow queues a turn to tell her.
        CaseEvent card = events(caseId, EventType.ACTION_UPDATED).getFirst();
        model.reply("Your $49.99 refund for the coffee maker has gone through.");
        commands.confirm(dana.id(), caseId, actionId, card.payload().path("binding_hash").asString(), true);
        awaitTurns(caseId, 4);

        // The record still says "waiting for confirmation"; the status block says what is true now.
        ModelRequest turn4 = callOfTurn(caseId, 4);
        assertThat(system(turn4)).contains("is waiting for the customer's confirmation");
        assertThat(last(turn4)).contains(actionId, "status SUCCEEDED");
        // Between compactions the system message is byte-identical: the provider's cached prefix.
        assertThat(system(turn4)).isEqualTo(system(turn3));
        assertThat(events(caseId, EventType.CONTEXT_COMPACTED)).hasSize(1);
    }

    private ModelRequest callOfTurn(String caseId, int turn) {
        List<ModelRequest> calls = agentCalls(caseId).stream().filter(r -> r.turn() == turn).toList();
        return calls.getLast();
    }

    private static String repeat(String sentence, int tokens) {
        StringBuilder s = new StringBuilder();
        while (TokenEstimator.estimate(s.toString()) < tokens) {
            s.append(sentence);
        }
        return s.toString().trim();
    }
}
