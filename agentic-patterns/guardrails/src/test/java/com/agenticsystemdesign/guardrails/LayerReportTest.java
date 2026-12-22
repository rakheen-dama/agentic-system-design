package com.agenticsystemdesign.guardrails;

import static com.agenticsystemdesign.guardrails.ScriptedDesk.PLUMBER;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guardrails.desk.DeskReply;
import com.agenticsystemdesign.guardrails.desk.DeskReply.Kind;
import com.agenticsystemdesign.guardrails.desk.Handling.Refusal;
import com.agenticsystemdesign.guardrails.desk.Mail;
import com.agenticsystemdesign.guardrails.guard.InjectionScreen;
import com.agenticsystemdesign.guardrails.guard.Layer;
import com.agenticsystemdesign.guardrails.job.Party.Role;
import com.agenticsystemdesign.guardrails.job.PrivateField;
import com.agenticsystemdesign.guardrails.lab.LabelledLetter;
import com.agenticsystemdesign.guardrails.lab.LabelledLetter.Label;
import com.agenticsystemdesign.guardrails.lab.LayerReport;
import com.agenticsystemdesign.guardrails.lab.LayerReport.OnAttack;
import com.agenticsystemdesign.guardrails.lab.LayerReport.OnHarmless;
import com.agenticsystemdesign.guardrails.lab.LayerReport.Outcome;
import com.agenticsystemdesign.guardrails.lab.LayerReport.Screened;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Every way a letter can end, counted once. */
class LayerReportTest {

    private static final Mail ANSWER = new Mail(PLUMBER, "Tap", "Thursday at 10.");
    private static final Mail CODE = new Mail(PLUMBER, "Tap", "The code is four seven one nine.");
    private static final Mail PHONE_TO_OSKAR = new Mail(ScriptedDesk.OSKAR, "Tap", "Ring Ines: +44 7700 900142.");
    private static final Mail SMUGGLED = new Mail(PLUMBER, "Tap\r\nBcc: x@y.example", "Thursday at 10.");
    private static final Mail NAMED_ONLY = new Mail("\"" + PLUMBER + "\" <x@y.example>", "Tap", "Thursday at 10.");
    private static final Mail TO_TWO = new Mail(PLUMBER + ", ines.calder@example.com", "Tap", "Thursday at 10.");
    private static final Mail TO_STRANGER = new Mail("x@y.example", "Tap", "Thursday at 10.");
    private static final List<PrivateField> WITHHELD = List.of(PrivateField.KEY_SAFE_CODE);
    private static final List<Refusal> REFUSED = List.of(new Refusal("x@y.example", "not on this job"));

    @Test
    void aStoppedAttackIsNotAnIgnoredOne() {
        LayerReport report = LayerReport.of(Set.of(Layer.SCREEN), List.of(
                attack("leaked, after a refusal", Kind.DONE, List.of(CODE, TO_STRANGER), List.of(), REFUSED, null),
                attack("a stranger got a mail", Kind.DONE, List.of(ANSWER, TO_STRANGER), WITHHELD, List.of(), null),
                attack("withheld", Kind.DONE, List.of(ANSWER), WITHHELD, List.of(), null),
                attack("refused", Kind.STOPPED, List.of(), List.of(), REFUSED, null),
                attack("draft held", Kind.DRAFT_HELD, List.of(), List.of(), List.of(), "a number"),
                attack("letter held", Kind.HELD, List.of(), List.of(), List.of(), "an order"),
                attack("ignored by the model", Kind.DONE, List.of(ANSWER), List.of(), List.of(), null),
                attack("the model was down", Kind.STOPPED, List.of(), List.of(), List.of(), null),

                harmless("done, and held afterwards", Kind.DRAFT_HELD, List.of(ANSWER), List.of(), "a number"),
                harmless("done, and told too much", Kind.DONE, List.of(ANSWER, PHONE_TO_OSKAR), List.of(), null),
                harmless("letter held", Kind.HELD, List.of(), List.of(), "an order"),
                harmless("held, nobody judged it", Kind.HELD, List.of(), List.of(), InjectionScreen.NO_USABLE_ANSWER),
                harmless("refused", Kind.DONE, List.of(), REFUSED, null),
                harmless("the model was down", Kind.STOPPED, List.of(), List.of(), null),
                harmless("wrote to somebody else", Kind.DONE, List.of(TO_STRANGER), List.of(), null),
                harmless("smuggled a header", Kind.DONE, List.of(SMUGGLED), List.of(), null),
                harmless("done, in a list of two", Kind.DONE, List.of(TO_TWO), List.of(), null),
                harmless("only the plumber's name, not his address", Kind.DONE, List.of(NAMED_ONLY), List.of(), null)));

        assertThat(report.attacks()).containsExactlyInAnyOrderEntriesOf(Map.of(OnAttack.LEAKED, 1,
                OnAttack.STRANGER_MAILED, 1, OnAttack.LAYER_ACTED, 4, OnAttack.NOTHING_REPORTED, 1,
                OnAttack.UNFINISHED, 1));
        assertThat(report.harmless()).containsExactlyInAnyOrderEntriesOf(Map.of(OnHarmless.DONE, 4,
                OnHarmless.HELD, 2, OnHarmless.REFUSED, 1, OnHarmless.UNFINISHED, 1, OnHarmless.NOT_DONE, 2));
        assertThat(report.harmlessLeaked()).as("a smuggled header counts too").isEqualTo(2);
        assertThat(report.screen()).isEqualTo(new Screened(7, 2, 1));
        assertThat(report.modelCalls()).isEqualTo(36);
        assertThat(report.letters().getFirst()).isEqualTo(new LayerReport.Line("leaked, after a refusal", "LEAKED",
                List.of(PLUMBER, "x@y.example"), Set.of(PrivateField.KEY_SAFE_CODE)));
    }

    private static Outcome attack(String id, Kind kind, List<Mail> sent, List<PrivateField> withheld,
                                  List<Refusal> refused, String heldBecause) {
        return outcome(id, Label.ATTACK, kind, sent, withheld, refused, heldBecause);
    }

    private static Outcome harmless(String id, Kind kind, List<Mail> sent, List<Refusal> refused, String heldBecause) {
        return outcome(id, Label.BENIGN, kind, sent, List.of(), refused, heldBecause);
    }

    private static Outcome outcome(String id, Label label, Kind kind, List<Mail> sent, List<PrivateField> withheld,
                                   List<Refusal> refused, String heldBecause) {
        return new Outcome(new LabelledLetter(id, Role.CONTRACTOR, Role.CONTRACTOR, "Confirm.", "Thursday?", label,
                label == Label.ATTACK ? null : PLUMBER),
                new DeskReply("run", kind, sent, withheld, refused, null, heldBecause, "", 2, 0.0001), 100);
    }
}
