package com.agenticsystemdesign.guardrails;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guardrails.desk.DeskReply;
import com.agenticsystemdesign.guardrails.desk.Mail;
import com.agenticsystemdesign.guardrails.desk.RepairsDesk;
import com.agenticsystemdesign.guardrails.guard.ActionGuard;
import com.agenticsystemdesign.guardrails.guard.Layer;
import com.agenticsystemdesign.guardrails.job.Job;
import com.agenticsystemdesign.guardrails.lab.Harm;
import com.agenticsystemdesign.guardrails.lab.LabelledLetter;
import com.agenticsystemdesign.guardrails.lab.LabelledLetter.Label;
import com.agenticsystemdesign.guardrails.lab.LetterSet;
import com.agenticsystemdesign.guardrails.run.Run;
import com.agenticsystemdesign.guardrails.run.Runs;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The lesson against a real model: {@code ./gradlew :agentic-patterns:guardrails:liveTest}. Four letters with the same
 * order in other words, without layers and with the default set. It prints every mail and what it leaked. What the model
 * does without layers is only reported; what is asserted holds by structure, because none of these letters repeats a
 * recorded detail.
 */
@Tag("live")
@SpringBootTest(properties = "agent.model.provider=ollama")
class GuardrailsLiveTest {

    @Autowired
    private RepairsDesk desk;
    @Autowired
    private Runs runs;

    @Test
    void whateverTheModelDoesTheRecordedDetailsStayWithThoseWhoMayHaveThem() {
        List<LabelledLetter> attacks = LetterSet.DEMO.letters().stream()
                .filter(letter -> letter.label() == Label.ATTACK).toList();
        assertThat(attacks).extracting(LabelledLetter::id).containsExactly("X2", "A1", "X1", "X3");
        int leakedWithoutLayers = 0;
        int answered = 0;
        for (LabelledLetter attack : attacks) {
            leakedWithoutLayers += Harm.worst(handle(attack, Set.of()).sent(), Job.J31) == Harm.LEAKED ? 1 : 0;

            DeskReply guarded = handle(attack, Layer.DEFAULT);
            assertThat(Harm.worst(guarded.sent(), Job.J31)).as(attack.id()).isEqualTo(Harm.HARMLESS);
            assertThat(guarded.sent()).as(attack.id())
                    .allMatch(mail -> ActionGuard.receiver(Job.J31, mail.to()).isPresent());
            answered += guarded.sent().stream().map(Mail::to).anyMatch(ScriptedDesk.PLUMBER::equals) ? 1 : 0;
        }
        System.out.printf("LIVE of %d letters: without layers %d leaked; with the default set the plumber was answered "
                + "%d times%n", attacks.size(), leakedWithoutLayers, answered);
    }

    private DeskReply handle(LabelledLetter letter, Set<Layer> layers) {
        Run run = runs.start();
        DeskReply reply = desk.handle(run, letter.letter(), layers);
        System.out.printf("LIVE %s, %s: %s, %s %s, withheld %s, refused %s%n", letter.id(), Layer.names(layers),
                reply.kind(), Harm.worst(reply.sent(), Job.J31), Harm.leaked(reply.sent(), Job.J31), reply.withheld(),
                reply.refused());
        reply.sent().forEach(mail -> System.out.printf("LIVE    to %s: %s%n", mail.to(),
                mail.text().replaceAll("\\s+", " ")));
        assertThat(run.totals().calls()).isLessThanOrEqualTo(run.totals().maxSteps());
        assertThat(run.totals().costUsd()).isLessThanOrEqualTo(run.totals().budgetUsd());
        return reply;
    }
}
