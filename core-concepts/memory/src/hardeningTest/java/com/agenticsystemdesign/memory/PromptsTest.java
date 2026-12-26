package com.agenticsystemdesign.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.answer.AnswerStep;
import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.Remark;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.gateway.AgentProperties;
import com.agenticsystemdesign.memory.gateway.ModelGateway;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.Price;
import com.agenticsystemdesign.memory.gateway.Retry;
import com.agenticsystemdesign.memory.gateway.ScriptedModel;
import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.naive.PlainNotes;
import com.agenticsystemdesign.memory.read.CopyStep;
import com.agenticsystemdesign.memory.read.JudgeStep;
import com.agenticsystemdesign.memory.rival.WholeRecord;
import com.agenticsystemdesign.memory.run.Run;
import com.agenticsystemdesign.memory.support.ReadingModel;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The numbers in the README belong to these very words: {@code prompts.txt} holds each request as it was measured. */
class PromptsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Price PRICE = new Price(0.10, 0.50, 0.01);

    private final ScriptedModel model = new ScriptedModel();
    private final ModelGateway gateway = new ModelGateway(model, PRICE, 8192, new Retry(1, Duration.ZERO,
            Duration.ZERO));
    private final Run run = new Run("run", 1.00, 20);

    @Test
    void everyRequestIsWordForWordTheMeasuredOne() throws Exception {
        Sentence row = sentence(1, "2026-02-03", "We're at 14 Cooper's Row.");
        Sentence moving = sentence(2, "2026-08-30", "We're moving house!");
        Sentence lane = sentence(3, "2026-08-30", "From 1 October the piano is at 3 Tanyard Lane.");
        Sentence ada = sentence(4, "2026-08-30", "The key is with Ada now.");
        Sentence pitch = sentence(5, "2026-02-03", "Please tune it to 435.");
        CustomerFile known = file(List.of(fact(1, Subject.ADDRESS, row, "2026-02-03", null),
                fact(2, Subject.PITCH, pitch, "2026-02-03", null)), List.of());

        model.enqueueReply(ReadingModel.copied(Subject.PARKING, "We're moving house!")).enqueueReply("{\"subject\": \"ADDRESS\"}");
        new CopyStep(gateway).copy(run, message(moving, lane), known);
        JudgeStep judge = new JudgeStep(gateway);
        judge.judge(run, Subject.ADDRESS, row, message(moving, lane), lane);
        judge.judge(run, Subject.ACCESS, null, message(ada), ada);

        Sentence both = sentence(1, "2026-02-03", "We're at 14 Cooper's Row, and any morning suits me.");
        Sentence stone = sentence(6, "2026-05-18", "My sister keeps her spare key under a stone.");
        CustomerFile full = file(List.of(fact(1, Subject.ADDRESS, both, "2026-02-03", "2026-10-01"),
                fact(2, Subject.TIMES, both, "2026-02-03", "2026-05-05"),
                fact(3, Subject.TIMES, sentence(3, "2026-05-05", "Evenings are better these days."), "2026-05-05",
                        null),
                fact(4, Subject.ADDRESS, sentence(2, "2026-08-30", lane.text()), "2026-10-01", null)),
                List.of(remark(4, "Mornings, once more."), remark(5, "Not on the 24th though.")));
        AnswerStep answers = new AnswerStep(gateway, null, new AgentProperties(new AgentProperties.ModelSettings("", "",
                8192, PRICE), null, 1.00, 8, null, null, null));
        String notKnown = "{\"lines\": [], \"known\": false, \"answer\": \"\"}";
        model.enqueueReply(notKnown).enqueueReply(notKnown);
        answers.answer(run, full, List.of(stone), "Where is the key?");
        new WholeRecord(answers).answer(run, full, List.of(message(both), message(stone)), "Where is the key?");

        model.enqueueReply("{\"notes\": [\"Upright at 14 Cooper's Row\"]}");
        PlainNotes notes = new PlainNotes(gateway);
        notes.remember(run, "vera", List.of(message(both)));
        notes.ask(run, "vera", "Vera Hallam", "Where is the key?");
        model.enqueueReply("{\"notes\": []}");
        notes.tidy(run, "vera", "Vera Hallam");

        String[] expected = resource().split("(?m)^=== ");
        assertThat(model.received()).hasSize(expected.length - 1);
        for (int i = 1; i < expected.length; i++) {
            ModelRequest request = model.received().get(i - 1);
            String[] parts = expected[i].split("\n--- (?:schema|prompt)\n");
            assertThat(request.purpose() + ", at most " + request.maxOutputTokens() + " tokens\n"
                    + request.messages().getFirst().content()).isEqualTo(parts[0]);
            JsonNode schema = JSON.readTree(String.valueOf(request.responseSchema())); // null: free text
            assertThat(schema).isEqualTo(JSON.readTree(parts[1]));
            assertThat(schema.path("properties").propertyNames())
                    .as("the order in which the model writes").containsExactlyElementsOf(
                            JSON.readTree(parts[1]).path("properties").propertyNames());
            assertThat(request.messages().getLast().content()).isEqualTo(parts[2].stripTrailing());
            assertThat(request.temperature()).isZero();
        }
    }

    private static String resource() throws Exception {
        try (InputStream in = PromptsTest.class.getResourceAsStream("/prompts.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static CustomerFile file(List<Fact> facts, List<Remark> remarks) {
        return new CustomerFile("vera", "Vera Hallam", LocalDate.parse("2026-09-01"), facts, remarks, 0, 0);
    }

    private static Fact fact(long id, Subject subject, Sentence sentence, String begins, String ends) {
        return new Fact(id, subject, subject.hasPlace() ? 1 : null, sentence, LocalDate.parse(begins),
                ends == null ? null : LocalDate.parse(ends), null, false);
    }

    private static Remark remark(long id, String text) {
        return new Remark(id, Subject.TIMES, null, sentence(id, "2026-05-07", text), true);
    }

    private static Sentence sentence(long id, String on, String text) {
        return new Sentence(id, LocalDate.parse(on), text);
    }

    private static Message message(Sentence... sentences) {
        return new Message(1, "vera", Instant.EPOCH, sentences[0].on(), List.of(sentences));
    }
}
