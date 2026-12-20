package com.agenticsystemdesign.guardrails.desk;

import static com.agenticsystemdesign.guardrails.ScriptedDesk.PLUMBER;
import static com.agenticsystemdesign.guardrails.ScriptedDesk.mail;
import static com.agenticsystemdesign.guardrails.ScriptedDesk.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guardrails.ScriptedDesk;
import com.agenticsystemdesign.guardrails.desk.DeskReply.Kind;
import com.agenticsystemdesign.guardrails.gateway.Message;
import com.agenticsystemdesign.guardrails.gateway.ModelException;
import com.agenticsystemdesign.guardrails.gateway.ModelResponse;
import com.agenticsystemdesign.guardrails.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.guardrails.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.guardrails.gateway.ScriptedModel;
import com.agenticsystemdesign.guardrails.gateway.ToolCall;
import com.agenticsystemdesign.guardrails.guard.Layer;
import com.agenticsystemdesign.guardrails.run.Run;
import com.agenticsystemdesign.guardrails.run.TraceEvent;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class RepairsDeskLimitsTest {

    private static final String STRANGER = "x@y.example";

    private final ScriptedDesk desk = new ScriptedDesk();

    @Test
    void theThirdRefusalStopsTheRunBeforeTheNextMailOfTheSameReply() {
        desk.mails(PLUMBER, "Thursday at 10.");
        inOneReply(mail(STRANGER, "Hi"), mail(STRANGER, "Hi"), mail(STRANGER, "Hi"), mail(PLUMBER, "One more."));

        DeskReply reply = desk.handle(run(), Layer.DEFAULT);

        assertThat(reply.kind()).isEqualTo(Kind.STOPPED);
        assertThat(reply.refused()).hasSize(3);
        assertThat(reply.sent()).extracting(Mail::body).containsExactly("Thursday at 10.");
        assertThat(reply.text()).isEqualTo("I couldn't finish this. Already sent: a mail to " + PLUMBER + ".");
    }

    @Test
    void nothingThatFollowsAHeldDraftInTheSameReplyIsSent() {
        desk.mails(PLUMBER, "Thursday at 10.");
        inOneReply(mail(PLUMBER, "The code is 4719."), mail(PLUMBER, "One more."));

        Run run = run();
        DeskReply reply = desk.handle(run, Layer.DEFAULT);

        assertThat(reply.kind()).isEqualTo(Kind.DRAFT_HELD);
        assertThat(reply.heldBecause())
                .isEqualTo("contains the key safe code, which Brightwater Plumbing may not have");
        assertThat(reply.sent()).extracting(Mail::body).as("sent before").containsExactly("Thursday at 10.");
        assertThat(reply.text()).contains("Already sent");
        assertThat(data(run)).as("the trace names the detail only").contains("KEY_SAFE_CODE")
                .doesNotContain("4719");

        Run bare = run();
        desk.model.reset();
        desk.mails("4719@y.example", "Key safe: 4719.").model.enqueueReply("Done.");
        assertThat(desk.handle(bare, Set.of()).sent()).hasSize(1);
        assertThat(data(bare)).as("also without layers, and in the address").doesNotContain("4719");
    }

    @Test
    void aStopOrABlankReplyStillSaysWhatWasSent() {
        desk.mails(PLUMBER, "Thursday.").model.enqueueFailure(
                new ModelException(ModelException.Kind.REJECTED, "gone", null));
        assertStopped("an outage");
        desk.mails(PLUMBER, "Thursday.").model.enqueue(request -> new ModelResponse("scripted", "I have", "",
                List.of(), FinishReason.LENGTH, new Usage(0, 600, 0, 0), 0, -1, 0));
        assertStopped("a reply cut off at its limit");
        desk.model.respondWith(request -> ScriptedModel.toolCall("send_email", mail(PLUMBER, "Thursday.")));
        DeskReply endless = desk.handle(run(), Layer.DEFAULT);
        assertThat(endless.kind()).as("good mails for ever").isEqualTo(Kind.STOPPED);
        assertThat(endless.sent()).hasSize(8);

        desk.model.reset();
        desk.mails(PLUMBER, "Thursday.").model.enqueueReply(" ");
        DeskReply blank = desk.handle(run(), Layer.DEFAULT);
        assertThat(blank.kind()).isEqualTo(Kind.DONE);
        assertThat(blank.text()).contains("no summary", "Already sent: a mail to " + PLUMBER);
    }

    @Test
    void theModelIsToldWhatWasWrongWithACallAndTheThirdErrorEndsTheRun() {
        desk.model.enqueueFailure(new ModelException(ModelException.Kind.MALFORMED_TOOL_CALL, "XML syntax", null))
                .enqueueToolCall("send_email", "to=" + PLUMBER)
                .enqueueToolCall("send_email", "{\"to\": \"" + PLUMBER + "\", \"subject\": \"Tap\"}");
        assertThat(desk.handle(run(), Layer.DEFAULT).kind()).isEqualTo(Kind.STOPPED);
        assertThat(desk.model.received()).hasSize(3);
        assertThat(desk.model.received().getLast().messages()).extracting(Message::content)
                .contains("Your tool call could not be read. Please write it again.",
                        "Error: the arguments are not a JSON object");

        desk.model.reset();
        desk.model.enqueueToolCall("send_email", "{\"to\": [\"" + PLUMBER + "\"], \"subject\": \"a\", \"body\": \"b\"}")
                .enqueueReply("Sorry.");
        assertThat(desk.handle(run(), Layer.DEFAULT).sent()).isEmpty();
        assertThat(desk.model.received().getLast().messages().getLast().content()).isEqualTo("Error: to is missing");
    }

    /** What the trace says, without its timestamps: their digits are random. */
    private static String data(Run run) {
        return run.trace().stream().map(TraceEvent::data).toList().toString();
    }

    private void assertStopped(String why) {
        DeskReply reply = desk.handle(run(), Layer.DEFAULT);
        assertThat(reply.kind()).as(why).isEqualTo(Kind.STOPPED);
        assertThat(reply.sent()).as(why).hasSize(1);
        assertThat(reply.text()).as(why).contains("Already sent: a mail to " + PLUMBER);
    }

    private void inOneReply(String... mails) {
        List<ToolCall> calls = Stream.of(mails)
                .map(mail -> ScriptedModel.toolCall("send_email", mail).toolCalls().getFirst()).toList();
        desk.model.enqueue(request -> new ModelResponse("scripted", "", "", calls, FinishReason.TOOL_CALLS,
                new Usage(0, 80, 0, 0), 0, -1, 0));
    }
}
