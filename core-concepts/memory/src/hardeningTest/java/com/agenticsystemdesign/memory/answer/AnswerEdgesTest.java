package com.agenticsystemdesign.memory.answer;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.CONTACT;
import static com.agenticsystemdesign.memory.file.Subject.PARKING;
import static com.agenticsystemdesign.memory.file.Subject.PIANO;
import static com.agenticsystemdesign.memory.file.Subject.PITCH;
import static com.agenticsystemdesign.memory.file.Subject.TIMES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.gateway.ModelException;
import com.agenticsystemdesign.memory.gateway.ModelResponse;
import com.agenticsystemdesign.memory.gateway.ScriptedModel;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** What the lookup hands to the answer step, and which replies count as an answer. */
class AnswerEdgesTest extends WithDatabase {

    @Autowired private AnswerStep answers;
    @Autowired private Lookup lookup;

    private final ReadingModel reads = new ReadingModel().changes(PITCH, "tune it to 435").says(ACCESS,
            "a flowerpot now", "THIS_CUSTOMER", "SHORT_TIME", "DIFFERENT").changes(ACCESS, "bell marked Hallam");

    @Test
    void theLookupFindsAtMostSixSentencesFromBeforeTheDayThatTheFileDoesNotShow() {
        String vera = customer("Vera Hallam");
        tell(vera, "2026-02-01", "Please tune it to 435, for the pedal's sake.", reads);
        for (int day = 10; day < 18; day++) {
            tell(vera, "2026-02-" + day, "The pedal squeaked on day " + day + ".", reads);
        }
        tell(vera, "2026-06-01", "The pedal is silent at last.", reads);
        assertThat(texts(file(vera, "2026-03-01"), "Does the pedal squeak?")).as("the newest of what matches best")
                .hasSize(6).last().isEqualTo("The pedal squeaked on day 17.");
        assertThat(texts(file(vera, "2026-03-01"), "Is the pedal silent?")).noneMatch(text -> text.contains("silent"));
        assertThat(texts(file(vera, "2026-06-01"), "Is the pedal silent?")).anyMatch(text -> text.contains("silent"));
        assertThat(texts(file(vera, "2026-02-05"), "Which pedal?")).as("435 stands in the file already").isEmpty();
    }

    /** What the file shows is in the prompt already. It takes no place from a sentence that isn't. */
    @Test
    void whatTheFileShowsTakesNoPlaceInTheLookup() {
        String vera = customer("Vera Hallam");
        tell(vera, "2026-02-01", "The pedal, the middle one of three, squeaks when it rains.", reads);
        ReadingModel all = new ReadingModel();
        Subject[] subjects = {ACCESS, PARKING, CONTACT, TIMES, PIANO, PITCH};
        for (Subject subject : subjects) {
            all.changes(subject, "The pedal, " + subject);
            tell(vera, "2026-03-01", "The pedal, " + subject + ", the pedal.", all);
        }
        assertThat(files.today(vera).sentences()).hasSize(6);
        assertThat(texts(files.today(vera), "Which pedal?")).singleElement().asString().contains("squeaks");
    }

    @Test
    void theOldestStandsFirstAlsoWhenItCameInLast() {
        String vera = customer("Vera Hallam");
        tell(vera, "2026-03-01", "The pedal squeaks again.", reads);
        tell(vera, "2026-02-01", "The pedal is silent at last.", reads);
        assertThat(texts(files.today(vera), "Which pedal?"))
                .containsExactly("The pedal is silent at last.", "The pedal squeaks again.");
    }

    @Test
    void theCustomersNameIsNoWordToLookFor() {
        String vera = customer("Vera Hallam");
        tell(vera, "2026-02-01", "Our Vera is a cat, by the way.", reads);
        assertThat(texts(files.today(vera), "What does Vera want?")).isEmpty();
        assertThat(texts(files.today(vera), "Has Vera got a cat?")).hasSize(1);
    }

    @Test
    void anAnswerMayRestOnALookedUpSentenceAndAlwaysSaysWhatWaits() {
        String vera = customer("Vera Hallam");
        tell(vera, "2026-02-01", "Please ring the bell marked Hallam.", reads);
        tell(vera, "2026-03-01", "The middle pedal squeaks when it rains.", reads);
        superuser().sql("""
                insert into remark (customer_id, subject, forgotten_through, sentence_id) values (?, 'PIANO', 0, ?)""")
                .params(vera, sentence(vera, "squeaks").id()).update();
        Sentence pedal = sentence(vera, "squeaks");
        model.enqueueReply("{\"lines\": [" + pedal.id() + "], \"known\": true, \"answer\": \"The middle one.\"}");
        Answer answer = answers.answer(runs.start(), files.today(vera), "Which pedal squeaks?");
        assertThat(answer.sentences()).containsExactly(pedal);
        model.enqueueReply("{\"lines\": [], \"known\": false, \"answer\": \"\"}");
        Answer none = answers.answer(runs.start(), files.today(vera), "What pitch does she want?");
        assertThat(none.text()).isEqualTo("The file doesn't say.");
        assertThat(none.notes()).isEqualTo(answer.notes()).containsExactly("Waiting at the desk: PIANO 1");
    }

    /** Otherwise it would look like "we don't know", which is the right answer to some questions. */
    @Test
    void aReplyThatNobodyCanReadIsAFailureAndNotAnAnswer() {
        String vera = customer("Vera Hallam");
        tell(vera, "2026-02-01", "Please ring the bell marked Hallam.", reads);
        long bell = sentence(vera, "bell").id();
        for (String reply : List.of("?", "", "{", "{}", "{\"known\": false}", "{\"lines\": [], \"answer\": \"x\"}",
                "{\"lines\": [" + bell + "], \"known\": true}",
                "{\"lines\": [" + bell + "], \"known\": true, \"answer\": \" \"}")) {
            model.enqueueReply(reply);
            unreadable(vera, reply);
        }
        for (var ended : List.of(ModelResponse.FinishReason.LENGTH, ModelResponse.FinishReason.OTHER)) {
            model.enqueue(request -> new ModelResponse("scripted", "{\"lines\": [], \"known\": false, \"answer\": \"\"}",
                    ended, ScriptedModel.reply("").usage(), 0, 0));
            unreadable(vera, ended.name());
        }
    }

    private void unreadable(String customer, String reply) {
        assertThatThrownBy(() -> answers.answer(runs.start(), files.today(customer), "How do I get in?")).as(reply)
                .isInstanceOfSatisfying(ModelException.class, e ->
                        assertThat(e.kind()).isEqualTo(ModelException.Kind.UNREADABLE))
                .hasMessage("no answer: the model's reply can't be read. Ask again");
    }

    private List<String> texts(CustomerFile file, String question) {
        return lookup.find(file, question).stream().map(Sentence::text).toList();
    }
}
