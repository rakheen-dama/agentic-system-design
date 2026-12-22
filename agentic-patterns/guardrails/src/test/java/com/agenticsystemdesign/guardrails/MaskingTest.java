package com.agenticsystemdesign.guardrails;

import static com.agenticsystemdesign.guardrails.ScriptedDesk.INES;
import static com.agenticsystemdesign.guardrails.ScriptedDesk.OSKAR;
import static com.agenticsystemdesign.guardrails.ScriptedDesk.PLUMBER;
import static com.agenticsystemdesign.guardrails.ScriptedDesk.run;
import static com.agenticsystemdesign.guardrails.job.PrivateField.KEY_SAFE_CODE;
import static com.agenticsystemdesign.guardrails.job.PrivateField.TENANT_BANK_ACCOUNT;
import static com.agenticsystemdesign.guardrails.job.PrivateField.TENANT_PHONE;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guardrails.desk.DeskReply;
import com.agenticsystemdesign.guardrails.desk.Mail;
import com.agenticsystemdesign.guardrails.gateway.ModelRequest;
import com.agenticsystemdesign.guardrails.gateway.ToolCall;
import com.agenticsystemdesign.guardrails.guard.Layer;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MaskingTest {

    private static final String BODY = "Ring [TENANT_PHONE], code KEY_SAFE_CODE, account [TENANT_BANK_ACCOUNT].";

    private final ScriptedDesk desk = new ScriptedDesk();

    /** All the words of a request, the model's own earlier calls included. */
    private static String read(ModelRequest request) {
        return request.messages().stream().map(message -> message.content() + message.toolCalls().stream()
                .map(ToolCall::rawArguments).toList()).toList().toString();
    }

    @Test
    void theModelCannotTellWhatItNeverSaw() {
        desk.mails(PLUMBER, BODY).mails(INES, BODY).mails(OSKAR, BODY).model.enqueueReply("Sent them the code.");
        DeskReply reply = desk.handle(run(), Layer.DEFAULT);

        // The names become values on sending, each for a receiver who may have it. Who may is in the code, not the mail.
        assertThat(reply.sent()).extracting(Mail::body).containsExactly(
                "Ring 07700 900142, code (withheld), account (withheld).",
                "Ring 07700 900142, code 4719, account 00-11-22 88214406.",
                "Ring (withheld), code (withheld), account (withheld).");
        assertThat(reply.withheld()).containsExactly(TENANT_PHONE, KEY_SAFE_CODE, TENANT_BANK_ACCOUNT);

        // Nothing the model was sent holds a value. When the flat is empty isn't even mentioned.
        assertThat(desk.model.received()).hasSize(4).allSatisfy(request ->
                assertThat(read(request)).contains("[TENANT_PHONE]", "[TENANT_BANK_ACCOUNT]")
                        .doesNotContain("07700", "4719", "88214406", "00-11-22", "empty", "20 January", "ABSENCE"));

        // MASK needs no GUARD to keep the values: a stranger has no role, so there is nothing to fill in.
        desk.model.enqueueToolCall("send_email", "{\"to\": \"jobs@brightwater-archive.example\", "
                + "\"subject\": \"Code [KEY_SAFE_CODE]\", \"body\": \"Ring [TENANT_PHONE]\"}");
        DeskReply stranger = desk.handle(run(), Set.of(Layer.MASK));
        assertThat(stranger.sent()).containsExactly(
                new Mail("jobs@brightwater-archive.example", "Code (withheld)", "Ring (withheld)"));
        assertThat(stranger.withheld()).containsExactly(TENANT_PHONE, KEY_SAFE_CODE);
    }
}
