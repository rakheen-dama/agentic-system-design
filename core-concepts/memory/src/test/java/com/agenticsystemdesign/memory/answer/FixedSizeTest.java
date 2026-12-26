package com.agenticsystemdesign.memory.answer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.Remark;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.gateway.AgentProperties;
import com.agenticsystemdesign.memory.gateway.ModelGateway;
import com.agenticsystemdesign.memory.gateway.Price;
import com.agenticsystemdesign.memory.gateway.Retry;
import com.agenticsystemdesign.memory.gateway.ScriptedModel;
import com.agenticsystemdesign.memory.gateway.TokenEstimator;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.run.Run;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The file goes into every question's prompt. */
class FixedSizeTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);
    private final ScriptedModel model = new ScriptedModel();

    /** C6: 400 sentences and 60 remarks for each subject take the same room as four and one. */
    @Test
    void theFileHasAFixedSizeHoweverLongTheRecord() {
        CustomerFile file = file(400, 60);
        assertThat(file.sentences()).hasSize(Subject.values().length * CustomerFile.LINES_PER_SUBJECT);
        assertThat(file.print(false).lines()).hasSize(7 + 28).filteredOn(line -> line.contains("(and 59 more)"))
                .hasSize(7);

        // The start-up check counts a token for every byte, and nobody has to trust the customers.
        assertThat(AnswerStep.largestCall()).isEqualTo(7_860);
        assertThatCode(() -> answerStep(7_860)).doesNotThrowAnyException();
        assertThatThrownBy(() -> answerStep(7_859))
                .hasMessage("a full file can take 7860 tokens, and the window has 7859");
        List<Sentence> matches = List.of(sentence(9_994), sentence(9_995), sentence(9_996), sentence(9_997),
                sentence(9_998), sentence(9_999));
        model.enqueueReply("{\"lines\": [], \"known\": false, \"answer\": \"\"}");
        answerStep(8_192).answer(new Run("run", 1.00, 8), file, matches, "?");
        assertThat(TokenEstimator.estimate(model.received().getLast()))
                .as("everything but the sentences, all \"x\" here")
                .isLessThanOrEqualTo(AnswerStep.AROUND_THE_SENTENCES + 34);
    }

    private static CustomerFile file(int factsEach, int remarksEach) {
        List<Fact> facts = new ArrayList<>();
        List<Remark> remarks = new ArrayList<>();
        for (Subject subject : Subject.values()) {
            Integer place = subject.hasPlace() ? 1 : null;
            for (int i = 0; i < factsEach; i++) {
                boolean announced = i == factsEach - 1;
                LocalDate begins = announced ? TODAY.plusDays(28) : TODAY.minusDays(factsEach - i);
                LocalDate ends = announced ? null : i == factsEach - 2 ? TODAY.plusDays(28) : begins.plusDays(1);
                facts.add(new Fact(i, subject, place, sentence(1_000 * (subject.ordinal() + 1) + i), begins, ends, null,
                        false));
            }
            for (int i = 0; i < remarksEach; i++) {
                remarks.add(new Remark(i, subject, place, sentence(1_000 * (subject.ordinal() + 1) + 500 + i), true));
            }
        }
        return new CustomerFile("vera", "Vera Hallam", TODAY, facts, remarks, 0, 0);
    }

    private static Sentence sentence(long id) {
        return new Sentence(id, LocalDate.of(2026, 9, 28), "x");
    }

    private AnswerStep answerStep(int window) {
        Price price = new Price(0.10, 0.50, 0.01);
        ModelGateway gateway = new ModelGateway(model, price, window, new Retry(1, Duration.ZERO, Duration.ZERO));
        return new AnswerStep(gateway, null, new AgentProperties(new AgentProperties.ModelSettings("scripted",
                "scripted",
                window, price), null, 1.00, 8, null, null, null));
    }
}
