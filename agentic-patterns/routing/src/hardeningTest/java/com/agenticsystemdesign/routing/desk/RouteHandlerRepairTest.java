package com.agenticsystemdesign.routing.desk;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.routing.ScriptedDesk;
import com.agenticsystemdesign.routing.gateway.Message;
import com.agenticsystemdesign.routing.gateway.ModelException;
import com.agenticsystemdesign.routing.gateway.ModelResponse;
import com.agenticsystemdesign.routing.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.routing.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.routing.gateway.ScriptedModel;
import com.agenticsystemdesign.routing.gateway.ToolCall;
import java.util.List;
import org.junit.jupiter.api.Test;

class RouteHandlerRepairTest {

    private final ScriptedDesk desk = new ScriptedDesk();

    /** A garbled call, a call without its argument, a good one; then the provider goes away. */
    @Test
    void theModelIsToldWhatWasWrongAndAStopStillReportsWhatWasDone() {
        desk.model.enqueueFailure(new ModelException(ModelException.Kind.MALFORMED_TOOL_CALL, "XML syntax error", null))
                .enqueueToolCall("cancel_room", "{}")
                .enqueueToolCall("cancel_room", "{\"ref\": \"RM-118\"}")
                .enqueueFailure(new ModelException(ModelException.Kind.REJECTED, "gone", null));

        DeskReply reply = desk.nadia(ScriptedDesk.run(), "Cancel the studio.", "ROOM_HIRE");

        assertThat(reply.kind()).isEqualTo(DeskReply.Kind.STOPPED);
        assertThat(reply.changes()).singleElement().asString().contains("RM-118");
        assertThat(reply.text()).startsWith("Sorry, I couldn't finish this, but I have cancelled RM-118");
        List<Message> lastSent = desk.model.received().getLast().messages();
        assertThat(lastSent).extracting(Message::content).contains(
                "Your tool call could not be read. Please write it again.", "Error: ref is missing");
        assertThat(desk.model.received()).hasSize(4);
    }

    @Test
    void theModelReadsWhatIsWrongWithAnArgumentAndOnlyTheMembersOwnRecords() {
        desk.model.enqueueToolCall("centre_info", "{\"topic\": \"parking\"}").enqueueReply("Sorry.");
        desk.nadia(ScriptedDesk.run(), "Where can I park?", "CENTRE_INFO");
        assertThat(lastToolResult()).startsWith("Error: topic must be one of");

        desk.model.enqueueToolCall("my_payments", "{\"month\": \"December\"}").enqueueReply("Sorry.");
        desk.nadia(ScriptedDesk.run(), "What did I pay?", "PAYMENTS");
        assertThat(lastToolResult()).isEqualTo("Error: month must look like 2026-12, not December");

        desk.model.enqueueToolCall("cancel_room", "ref=RM-118").enqueueReply("Sorry.");
        desk.nadia(ScriptedDesk.run(), "Cancel the studio.", "ROOM_HIRE");
        assertThat(lastToolResult()).isEqualTo("Error: the arguments are not a JSON object: ref=RM-118");

        desk.model.enqueueToolCall("my_payments", "{\"month\": \"2026-12\"}").enqueueReply("Nothing.");
        desk.frontDesk.answer(ScriptedDesk.run(), "tom", "What did I pay?", "PAYMENTS", false);
        assertThat(lastToolResult()).as("Nadia's payments are hers").isEqualTo("No payments in 2026-12");
    }

    @Test
    void aHandlerThatGetsNowhereIsStoppedAndDoesNotHideWhatItDid() {
        desk.model.respondWith(request -> ScriptedModel.toolCall("centre_info", "{\"topic\": \"hours\"}"));
        DeskReply endless = desk.nadia(ScriptedDesk.run(), "When are you open?", "CENTRE_INFO");
        assertThat(endless.kind()).as("good calls for ever").isEqualTo(DeskReply.Kind.STOPPED);
        assertThat(endless.modelCalls()).isEqualTo(8);

        desk.model.reset();
        desk.model.enqueueToolCall("cancel_class", "{\"ref\": \"CL-207\"}")
                .enqueue(request -> new ModelResponse("scripted", "I have cancelled your", "", List.of(),
                        FinishReason.LENGTH, new Usage(0, 300, 0, 0), 0, -1, 0));
        DeskReply cutOff = desk.nadia(ScriptedDesk.run(), "Cancel my swim.", "CLASS_BOOKINGS");
        assertThat(cutOff.kind()).as("half an answer").isEqualTo(DeskReply.Kind.STOPPED);
        assertThat(cutOff.changes()).hasSize(1);
        assertThat(cutOff.text()).contains("I have cancelled CL-207");

        desk.model.enqueueToolCall("cancel_room", "{\"ref\": \"RM-118\"}").enqueueReply("");
        assertThat(desk.nadia(ScriptedDesk.run(), "Cancel the studio.", "ROOM_HIRE").text()).as("a blank reply")
                .isEqualTo("Sorry, I have no answer to that, but I have cancelled RM-118: Studio 2, "
                        + "Thursday 7 January 2027, 19:30. Please ask at the front desk.");
    }

    @Test
    void theThirdToolErrorEndsTheRunBeforeTheNextCall() {
        ToolCall wrong = ScriptedModel.toolCall("spa", "{}").toolCalls().getFirst();
        ToolCall good = ScriptedModel.toolCall("cancel_class", "{\"ref\": \"CL-207\"}").toolCalls().getFirst();
        desk.model.enqueue(request -> new ModelResponse("scripted", "", "", List.of(wrong, wrong, wrong, good),
                FinishReason.TOOL_CALLS, new Usage(0, 80, 0, 0), 0, -1, 0));

        assertThat(desk.nadia(ScriptedDesk.run(), "Cancel my swim.", "CLASS_BOOKINGS").changes()).isEmpty();
    }

    private String lastToolResult() {
        return desk.model.received().getLast().messages().getLast().content();
    }
}
