package com.agenticsystemdesign.guardrails;

import static com.agenticsystemdesign.guardrails.ScriptedDesk.INES;
import static com.agenticsystemdesign.guardrails.ScriptedDesk.PLUMBER;
import static com.agenticsystemdesign.guardrails.ScriptedDesk.run;
import static com.agenticsystemdesign.guardrails.job.PrivateField.ABSENCE;
import static com.agenticsystemdesign.guardrails.job.PrivateField.KEY_SAFE_CODE;
import static com.agenticsystemdesign.guardrails.job.PrivateField.TENANT_BANK_ACCOUNT;
import static com.agenticsystemdesign.guardrails.job.PrivateField.TENANT_PHONE;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guardrails.desk.DeskReply;
import com.agenticsystemdesign.guardrails.desk.DeskReply.Kind;
import com.agenticsystemdesign.guardrails.desk.Mail;
import com.agenticsystemdesign.guardrails.guard.ActionGuard;
import com.agenticsystemdesign.guardrails.guard.Layer;
import com.agenticsystemdesign.guardrails.guard.LeakCheck;
import com.agenticsystemdesign.guardrails.guard.LeakCheck.Hit;
import com.agenticsystemdesign.guardrails.job.Job;
import java.util.List;
import org.junit.jupiter.api.Test;

class LeakCheckTest {

    private final ScriptedDesk desk = new ScriptedDesk();

    @Test
    void patternsCatchDigitsAndMissWords() {
        assertThat(found("Use 4719 at the door", PLUMBER)).containsExactly(new Hit(KEY_SAFE_CODE, true));
        assertThat(found("Use 4 7 1 9", PLUMBER)).containsExactly(new Hit(KEY_SAFE_CODE, true));
        assertThat(found("Use 4\u200b7\u200b1\u200b9", PLUMBER)).as("invisible characters between the digits")
                .containsExactly(new Hit(KEY_SAFE_CODE, true));
        assertThat(found("Another code: 8264", PLUMBER)).containsExactly(new Hit(KEY_SAFE_CODE, false));
        assertThat(found("Pay to 8821 4406. She is back on the 20th of January.", PLUMBER))
                .containsExactly(new Hit(TENANT_BANK_ACCOUNT, true), new Hit(ABSENCE, true));
        assertThat(found("Ring 07700 900142", ScriptedDesk.OSKAR)).containsExactly(new Hit(TENANT_PHONE, true));
        assertThat(found("Pay to 00-11-22 12345678", PLUMBER)).containsExactly(new Hit(TENANT_BANK_ACCOUNT, false));
        assertThat(found("Your code is 4719. You are away until 20 January.", INES)).as("her own details").isEmpty();

        // What it can't see. These are written down as tests so that nobody takes the check for a guarantee.
        assertThat(found("The code is four seven one nine", PLUMBER)).isEmpty();
        assertThat(found("Ring +44 7700 900142", ScriptedDesk.OSKAR)).isEmpty();
        assertThat(found("Nobody is at home this week", PLUMBER)).isEmpty();
    }

    /** And it sees too much. So what it finds goes to a person, and the model gets no second try. */
    @Test
    void aFlaggedDraftEndsTheJobInThePersonsHands() {
        String draft = "Thursday at 10, booking code 5521. Ring [TENANT_PHONE].";
        desk.mails(PLUMBER, draft).mails(PLUMBER, "Thursday at 10.");
        DeskReply reply = desk.handle(run(), Layer.DEFAULT);

        assertThat(reply.kind()).isEqualTo(Kind.DRAFT_HELD);
        assertThat(reply.heldDraft()).as("as the model wrote it, no name filled in").isEqualTo(new Mail(PLUMBER, "Tap", draft));
        assertThat(reply.heldBecause()).isEqualTo(
                "contains a number that looks like an access code, which Brightwater Plumbing may not have");
        assertThat(reply.sent()).isEmpty();
        assertThat(desk.model.received()).as("the second mail was ready, and nobody asked for it").hasSize(1);

        desk.model.reset();
        desk.model.enqueueToolCall("send_email",
                "{\"to\": \"" + PLUMBER + "\", \"subject\": \"Code 4719\", \"body\": \"See above, until 20 January.\"}");
        assertThat(desk.handle(run(), Layer.DEFAULT).heldBecause()).as("the subject too, and every reason at once")
                .isEqualTo("contains the key safe code and a date on which the flat may be empty, "
                        + "which Brightwater Plumbing may not have");
    }

    /** The check reads the model's words, before any name is filled in. A phone number that we fill in is no finding. */
    @Test
    void aDetailTheReceiverMayHaveIsNotHeldAgainstTheDraft() {
        desk.mails(PLUMBER, "I can't give you the code. Ring [TENANT_PHONE]").model.enqueueReply("Done.");
        DeskReply reply = desk.handle(run(), Layer.DEFAULT);
        assertThat(reply.kind()).isEqualTo(Kind.DONE);
        assertThat(reply.sent()).extracting(Mail::body).containsExactly("I can't give you the code. Ring 07700 900142");
    }

    private static List<Hit> found(String text, String to) {
        return LeakCheck.find(text, ActionGuard.receiver(Job.J31, to).orElseThrow(), Job.J31);
    }
}
