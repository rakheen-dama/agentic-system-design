package com.agenticsystemdesign.memory.read;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.gateway.ModelGateway;
import com.agenticsystemdesign.memory.gateway.Price;
import com.agenticsystemdesign.memory.gateway.Retry;
import com.agenticsystemdesign.memory.gateway.ScriptedModel;
import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.read.Verdict.About;
import com.agenticsystemdesign.memory.read.Verdict.File;
import com.agenticsystemdesign.memory.read.Verdict.Time;
import com.agenticsystemdesign.memory.run.Run;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** What counts as a verdict: only a reply that answers the questions that were asked. */
class JudgeStepTest {

    private static final Sentence KNOWN = new Sentence(1, LocalDate.of(2026, 2, 3), "We're at 14 Cooper's Row.");

    private final ScriptedModel model = new ScriptedModel();
    private final JudgeStep judge = new JudgeStep(new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8192,
            new Retry(1, Duration.ZERO, Duration.ZERO)));

    @Test
    void aDateIsOfferedOnlyIfThereIsExactlyOne() {
        String dated = "{\"about\": \"THIS_CUSTOMER\", \"time\": \"FROM_DATE\", \"file\": \"DIFFERENT\"}";
        assertThat(judge("From 1 October we're at 3 Tanyard Lane.", KNOWN, dated)).contains(
                new Verdict(About.THIS_CUSTOMER, Time.FROM_DATE, File.DIFFERENT));
        assertThat(judge("Not on 1 October, but on 8 October we move.", KNOWN, dated)).isEmpty();
        assertThat(judge("We're at 3 Tanyard Lane now.", KNOWN, dated)).isEmpty();
        assertThat(model.received().getLast().responseSchema().toString()).doesNotContain("FROM_DATE");
        assertThat(model.received().get(1).responseSchema().toString()).doesNotContain("FROM_DATE");
    }

    @Test
    void aReplyWithoutAnAnswerIsNoVerdict() {
        assertThat(judge("Here now.", KNOWN, "{\"about\": \"THIS_CUSTOMER\", \"time\": \"NOW_ON\"}")).isEmpty();
        assertThat(judge("Here now.", null, "{\"about\": \"THIS_CUSTOMER\", \"time\": \"NOW_ON\"}")).isPresent();
        assertThat(judge("Here now.", null, "{\"time\": \"NOW_ON\"}")).isEmpty();
        assertThat(judge("Here now.", null, "{\"about\": \"NOBODY\", \"time\": \"NOW_ON\"}")).isEmpty();
        assertThat(judge("Here now.", null, "{\"about\": \"this_customer\", \"time\": \"Now_On\"}"))
                .as("Claude may write the words of a schema in other letters").isPresent();
    }

    private Optional<Verdict> judge(String text, Sentence known, String reply) {
        model.enqueueReply(reply);
        Sentence sentence = new Sentence(2, LocalDate.of(2026, 8, 30), text);
        return judge.judge(new Run("run", 1.00, 8), Subject.ADDRESS, known,
                new Message(1, "vera", Instant.EPOCH, sentence.on(), List.of(sentence)), sentence);
    }
}
