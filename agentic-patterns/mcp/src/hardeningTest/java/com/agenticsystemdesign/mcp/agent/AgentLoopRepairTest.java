package com.agenticsystemdesign.mcp.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.mcp.Workshop;
import com.agenticsystemdesign.mcp.agent.AgentReply.Kind;
import com.agenticsystemdesign.mcp.gateway.Message;
import com.agenticsystemdesign.mcp.gateway.ModelException;
import com.agenticsystemdesign.mcp.gateway.ModelResponse;
import com.agenticsystemdesign.mcp.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.mcp.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.mcp.gateway.ScriptedModel;
import com.agenticsystemdesign.mcp.gateway.ToolCall;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** What the loop tells a model that makes mistakes, and when it gives up. */
class AgentLoopRepairTest {

    private static final String GOOD = "{\"tracking_number\": \"HR-55870\"}";

    @RegisterExtension
    static final Workshop workshop = new Workshop();

    @BeforeEach
    void approve() {
        workshop.approveBoth();
    }

    @Test
    void aGarbledCallGoesBackToTheModelWhichCanRepairIt() {
        workshop.model
                .enqueueFailure(new ModelException(ModelException.Kind.MALFORMED_TOOL_CALL, "XML syntax error", null))
                .enqueueToolCall("courier__track_parcel", "tracking_number=HR-55870")
                .enqueueToolCall("courier__track_parcel", GOOD)
                .enqueueReply("It is out for delivery.");

        AgentReply reply = workshop.ask("Where is HR-55870?");

        assertThat(reply.kind()).isEqualTo(Kind.ANSWERED);
        assertThat(reply.calls()).containsExactly("courier__track_parcel");
        assertThat(workshop.model.received().getLast().messages()).extracting(Message::content).contains(
                "Your tool call could not be read. Please write it again.",
                "Error: courier__track_parcel was not called: the arguments are not a JSON object: "
                        + "tracking_number=HR-55870");
    }

    @Test
    void theThirdFailedCallEndsTheRunBeforeTheNextOneIsMade() {
        ToolCall wrong = ScriptedModel.toolCall("track_parcel", GOOD).toolCalls().getFirst(); // no prefix
        ToolCall good = ScriptedModel.toolCall("courier__track_parcel", GOOD).toolCalls().getFirst();
        workshop.model.enqueue(request -> new ModelResponse("scripted", "", "", List.of(wrong, wrong, wrong, good),
                FinishReason.TOOL_CALLS, new Usage(0, 80, 0, 0), 0, -1, 0));

        AgentReply reply = workshop.ask("Where is HR-55870?");

        assertThat(reply.kind()).isEqualTo(Kind.STOPPED);
        assertThat(reply.modelCalls()).isEqualTo(1);
        assertThat(workshop.courier().calls()).isZero();
    }

    @Test
    void aRunThatNeverAnswersIsStopped() {
        workshop.model.respondWith(request -> ScriptedModel.toolCall("courier__track_parcel", GOOD));
        AgentReply endless = workshop.ask("Where is HR-55870?");
        assertThat(endless.kind()).as("good calls for ever").isEqualTo(Kind.STOPPED);
        assertThat(endless.modelCalls()).isEqualTo(8);

        workshop.model.reset();
        workshop.model.enqueue(request -> new ModelResponse("scripted", "It is out for", "", List.of(),
                FinishReason.LENGTH, new Usage(0, 400, 0, 0), 0, -1, 0));
        assertThat(workshop.ask("Where is it?").kind()).as("half an answer").isEqualTo(Kind.STOPPED);

        workshop.model.enqueueFailure(new ModelException(ModelException.Kind.REJECTED, "gone", null));
        assertThat(workshop.ask("Where is it?").kind()).as("no model").isEqualTo(Kind.STOPPED);

        workshop.model.enqueueReply(" ");
        assertThat(workshop.ask("Where is it?").text()).isEqualTo("Sorry, I have no answer to that.");
    }
}
