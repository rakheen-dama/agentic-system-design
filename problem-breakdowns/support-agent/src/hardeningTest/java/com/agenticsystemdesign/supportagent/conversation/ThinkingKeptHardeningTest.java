package com.agenticsystemdesign.supportagent.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.supportagent.gateway.Message;
import com.agenticsystemdesign.supportagent.gateway.ModelResponse;
import com.agenticsystemdesign.supportagent.gateway.ScriptedModel;
import org.junit.jupiter.api.Test;

/** A step's tool requests come back as one turn with Claude's own form of it, and no customer ever sees that form. */
class ThinkingKeptHardeningTest extends ConversationTestSupport {

    @Test
    void aStepIsRebuiltFromTheCaseLogWithItsSignedThinking() {
        TestCustomer dana = newCustomer();
        String caseId = caseFor(dana, "m1");
        var replay = new Message.Replay("anthropic", "[{\"signature\":\"s\"}]", "prefix", 12);
        model.enqueue(ScriptedModel.AGENT, request -> {
            ModelResponse r = ScriptedModel.toolCalls(model.call("search_policy", "{\"query\":\"returns\"}"),
                    model.call("search_policy", "{\"query\":\"damage\"}"));
            return new ModelResponse(r.provider(), r.model(), r.content(), r.reasoning(), r.toolCalls(),
                    r.finishReason(), r.usage(), r.timings(), r.costUsd(), replay);
        });
        model.reply("You have 30 days.");
        commands.postCustomerMessage(dana.id(), caseId, "m1", "My coffee maker arrived broken.");
        awaitTurns(caseId, 1);

        assertThat(agentCalls(caseId).get(1).messages()).filteredOn(Message::hasToolCalls).singleElement()
                .satisfies(m -> {
                    assertThat(m.toolCalls()).hasSize(2);
                    assertThat(m.replay()).isEqualTo(replay);
                });
        assertThat(log.after(caseId, 0, false)).noneMatch(e -> e.payload().toString().contains("signature"));
    }
}
