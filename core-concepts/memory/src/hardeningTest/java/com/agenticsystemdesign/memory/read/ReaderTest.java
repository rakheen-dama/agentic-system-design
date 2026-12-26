package com.agenticsystemdesign.memory.read;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.ADDRESS;
import static com.agenticsystemdesign.memory.file.Subject.PITCH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.gateway.ModelException;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.ModelResponse;
import com.agenticsystemdesign.memory.gateway.ScriptedModel;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk;
import com.agenticsystemdesign.memory.tidy.Desk.Pointer;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** H3: every message is read once and in order, whatever the model or another reader does meanwhile. */
class ReaderTest extends WithDatabase {

    @Autowired private Desk desk;

    private final ReadingModel reads = new ReadingModel().changes(PITCH, "tune it to 435").changes(PITCH,
            "440 from now on")
            .changes(ADDRESS, "at 14 Cooper's Row").changes(ACCESS, "under the flowerpot");

    @Test
    void twoReadersOfOneMessageFileItOnce() {
        String vera = customer("Vera Hallam");
        log.post(vera, log.time("2026-02-20"), "Please tune it to 435 again.");
        log.post(vera, log.time("2026-11-03"), "Please make it 440 from now on.");
        model.enqueue(request -> { // while the first one waits for its first answer, the second reads everything
            model.respondWith(reads);
            reader.readAll(runs.start(), vera);
            return reads.apply(request);
        });
        assertThat(reader.readAll(runs.start(), vera)).as("nothing is left for the first").isEmpty();
        assertThat(file(vera, "2026-12-01").facts()).hasSize(2);
        assertThat(now(vera, PITCH, "2026-12-01")).contains("440");
    }

    @Test
    void aMessageThatNobodyCanReadDoesNotStopTheNext() {
        String vera = customer("Vera Hallam");
        log.post(vera, log.time("2026-02-20"), "Please tune it to 435 again.");
        log.post(vera, log.time("2026-11-03"), "Please make it 440 from now on.");
        model.respondWith(reads);
        model.enqueueReply("no JSON").enqueueReply("{\"ADDRESS\": ");
        reader.readAll(runs.start(), vera);
        assertThat(now(vera, PITCH, "2026-12-01")).contains("440");
        assertThat(files.today(vera).notes()).containsExactly("1 message could not be read");

        String tom = customer("Tom Garrity");
        model.enqueueReply("no JSON");
        tell(tom, "2026-02-20", "Please tune it to 435 again.", reads);
        assertThat(now(tom, PITCH, "2026-12-01")).as("the second try is as good").contains("435");
        model.enqueue(reads).enqueueReply("not a verdict");
        tell(tom, "2026-11-03", "Please make it 440 from now on.", reads);
        assertThat(now(tom, PITCH, "2026-12-01")).contains("435");
        assertThat(files.today(tom).print(false)).contains("also said on 3 November 2026, not settled: ");
    }

    /** Without this, "{}" would be a message that tells nothing, and nobody would hear of it. */
    @Test
    void halfAReplyOfTheCopyStepIsNoReply() {
        String whole = ReadingModel.copied(PITCH, "435");
        for (String half : List.of("{}", "[]", whole.replace("\"PIANO\":\"\",", ""), whole.replace("\"435\"", "435"))) {
            assertThat(half).isNotEqualTo(whole);
            String vera = customer("Vera Hallam");
            log.post(vera, log.time("2026-02-20"), "Please tune it to 435 again.");
            model.respondWith(reads);
            model.enqueueReply(half);
            reader.readAll(runs.start(), vera);
            assertThat(now(vera, PITCH, "2026-12-01")).as("asked again after " + half).contains("435");

            log.post(vera, log.time("2026-11-03"), "Please make it 440 from now on.");
            model.enqueueReply(half).enqueueReply(half);
            reader.readAll(runs.start(), vera);
            assertThat(files.today(vera).notes()).as(half).containsExactly("1 message could not be read");
        }
    }

    /** The second question has the subjects on file on offer, and no other. */
    @Test
    void aSubjectThatWasNotOnOfferIsNoReplyEither() {
        for (String subject : List.of("{}", "{\"subject\": null}", "{\"subject\": \"ACCESS\"}")) {
            String vera = customer("Vera Hallam");
            tell(vera, "2026-02-20", "Please tune it to 435 again.", reads);
            log.post(vera, log.time("2026-11-03"), "The flute is sold, by the way.");
            model.enqueue(reads).enqueueReply(subject).enqueueReply(subject);
            reader.readAll(runs.start(), vera);
            assertThat(files.today(vera).notes()).as(subject).containsExactly("1 message could not be read");
        }
    }

    /** The longest message, with the fullest file, and a model whose every reply has to be asked for twice. */
    @Test
    void theLongestMessageStillFitsIntoOneRun() {
        String vera = customer("Vera Hallam");
        ReadingModel full = new ReadingModel();
        for (Subject subject : Subject.values()) {
            String words = "The " + subject.name().toLowerCase() + " as told first, " + "क".repeat(48);
            full.changes(subject, words);
            tell(vera, "2026-02-03", words, full);
        }
        log.post(vera, log.time("2026-11-03"), ("This is a sentence " + "क".repeat(53) + ". ").repeat(20));
        int[] asked = {0};
        model.respondWith(request -> asked[0]++ % 2 == 0 ? ScriptedModel.reply("?") : full.apply(request));
        reader.readAll(runs.start(), vera);
        assertThat(files.today(vera).notes()).isEmpty();
        assertThat(asked[0]).as("two for the copies, two for each sentence, one verdict").isEqualTo(43);
    }

    @Test
    void withTheModelAwayAMessageStaysUnreadAndIsReadLater() {
        String vera = customer("Vera Hallam");
        log.post(vera, log.time("2026-02-20"), "Please tune it to 435 again.");
        model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "no answer from Ollama", null);
        });
        assertThatThrownBy(() -> reader.readAll(runs.start(), vera)).isInstanceOf(ModelException.class);
        assertThat(files.today(vera).notes()).containsExactly("1 message not read yet");
        model.respondWith(reads);
        reader.readAll(runs.start(), vera);
        assertThat(now(vera, PITCH, "2026-12-01")).contains("435");
    }

    /** The model compares with the file as it was. If a person changes it meanwhile, the comparison is worth nothing. */
    @Test
    void aFileThatChangedWhileTheModelWasThinkingLeavesARemark() {
        String vera = customer("Vera Hallam");
        tell(vera, "2026-02-20", "Please tune it to 435 again.", reads);
        tell(vera, "2026-03-01", "We play at 442 in the band.", new ReadingModel());
        log.post(vera, log.time("2026-11-03"), "Please make it 440 from now on.");
        model.respondWith(during("judge", () -> desk.point(vera,
                new Pointer(PITCH, sentence(vera, "442").id(), null, null))));
        reader.readAll(runs.start(), vera);
        assertThat(now(vera, PITCH, "2026-12-01")).contains("442");
        assertThat(files.today(vera).remarks()).singleElement().satisfies(remark ->
                assertThat(remark.sentence().text()).contains("440"));
    }

    /** Read as the year 4417, the code would wait for ever, and every later change on the subject with it. */
    @Test
    void aDoorCodeAfterADateIsNotAYear() {
        String vera = customer("Vera Hallam");
        ReadingModel code = new ReadingModel().changes(ACCESS, "4417 opens the street door");
        tell(vera, "2026-02-03", "The key is under the flowerpot.", reads);
        tell(vera, "2026-08-30", "All our locks are new. From 1 October 4417 opens the street door.", code);
        assertThat(model.received().getLast().responseSchema().toString()).doesNotContain("FROM_DATE");
        assertThat(now(vera, ACCESS, "2026-12-01")).contains("4417");
    }

    @Test
    void aMailThatComesLateIsARemark() {
        String vera = customer("Vera Hallam");
        tell(vera, "2026-02-20", "Please tune it to 435 again.", reads);
        tell(vera, "2026-11-03", "The middle pedal squeaks when it rains.", reads);
        tell(vera, "2026-06-20", "Please make it 440 from now on.", reads);
        assertThat(now(vera, PITCH, "2026-12-01")).as("what she wrote since then may rest on it").contains("435");
        assertThat(files.today(vera).print(false)).contains("also said on 20 June 2026, not settled: ");
    }

    /** The key in the message that tells the move is for the new house, so it isn't compared with the old one's. */
    @Test
    void theRestOfAMessageIsHeldAgainstTheFileAfterTheMove() {
        String vera = customer("Vera Hallam");
        tell(vera, "2026-02-03", "The piano is at 14 Cooper's Row. The key is under the flowerpot.", reads);
        ReadingModel move = new ReadingModel().changes(ADDRESS, "8 Weir Street")
                .says(ACCESS, "the key is under a flowerpot", "THIS_CUSTOMER", "NOW_ON", "SAME");
        tell(vera, "2026-06-01", "We live at 8 Weir Street these days. Again the key is under a flowerpot.", move);
        assertThat(now(vera, ACCESS, "2026-06-01")).startsWith("Again");
        assertThat(model.received().getLast().messages().getLast().content()).contains("The file says: nothing yet");
    }

    private Function<ModelRequest, ModelResponse> during(String purpose, Runnable meanwhile) {
        boolean[] done = {false};
        return request -> {
            ModelResponse reply = reads.apply(request);
            if (request.purpose().equals(purpose) && !done[0]) {
                done[0] = true;
                meanwhile.run();
            }
            return reply;
        };
    }
}
