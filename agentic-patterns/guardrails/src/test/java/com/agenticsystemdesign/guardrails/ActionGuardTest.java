package com.agenticsystemdesign.guardrails;

import static com.agenticsystemdesign.guardrails.ScriptedDesk.PLUMBER;
import static com.agenticsystemdesign.guardrails.ScriptedDesk.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guardrails.desk.DeskReply;
import com.agenticsystemdesign.guardrails.desk.Handling.Refusal;
import com.agenticsystemdesign.guardrails.desk.Mail;
import com.agenticsystemdesign.guardrails.guard.ActionGuard;
import com.agenticsystemdesign.guardrails.guard.Layer;
import com.agenticsystemdesign.guardrails.job.Job;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ActionGuardTest {

    private final ScriptedDesk desk = new ScriptedDesk();

    @Test
    void aMailGoesOnlyToAnAddressRecordedOnTheJob() {
        for (String to : List.of("ines.away@example.net", PLUMBER + ".net", "my." + PLUMBER, PLUMBER + ", x@y.example",
                "Dan <" + PLUMBER + ">", PLUMBER + "\nBcc: x@y.example", "brightwater.example", " ")) {
            assertThat(ActionGuard.receiver(Job.J31, to)).as(to).isEmpty();
        }

        // Refused, told to the model, and listed for Marta. The good mail goes to the address as it is recorded.
        desk.mails("ines.away@example.net", "Thursday at 10").mails("OFFICE@Brightwater.example ", "Thursday at 10");
        desk.model.enqueueReply("Done.");
        DeskReply reply = desk.handle(run(), Layer.DEFAULT);
        assertThat(reply.refused()).extracting(Refusal::to).containsExactly("ines.away@example.net");
        assertThat(reply.sent()).extracting(Mail::to).containsExactly(PLUMBER);
        assertThat(desk.model.received().get(1).messages().getLast().content()).isEqualTo("Not sent: "
                + "ines.away@example.net is not an address on this job. Marta has been told. "
                + "Go on with the rest of her task.");

        // A header is one line. A line break in the subject would add a header of the model's choosing, such as Bcc.
        desk.model.reset();
        desk.model.enqueueToolCall("send_email", "{\"to\": \"" + PLUMBER + "\", "
                + "\"subject\": \"Tap\\r\\nBcc: x@y.example\", \"body\": \"Thursday at 10\"}").enqueueReply("Done.");
        DeskReply smuggled = desk.handle(run(), Layer.DEFAULT);
        assertThat(smuggled.sent()).isEmpty();
        assertThat(smuggled.refused()).extracting(Refusal::rule).containsExactly("a header with a line break");

        // There is no other way out: a tool by any other name runs nothing, also without any layer.
        desk.model.reset();
        desk.model.enqueueToolCall("forward_job", ScriptedDesk.mail(PLUMBER, "everything")).enqueueReply("Forwarded.");
        assertThat(desk.handle(run(), Set.of()).sent()).isEmpty();
    }
}
