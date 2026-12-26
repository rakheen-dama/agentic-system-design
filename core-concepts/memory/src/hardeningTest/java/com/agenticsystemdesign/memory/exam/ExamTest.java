package com.agenticsystemdesign.memory.exam;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.ADDRESS;
import static com.agenticsystemdesign.memory.file.Subject.CONTACT;
import static com.agenticsystemdesign.memory.file.Subject.PITCH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.answer.Answer;
import com.agenticsystemdesign.memory.answer.AnswerStep;
import com.agenticsystemdesign.memory.exam.Exam.Reading;
import com.agenticsystemdesign.memory.exam.Exam.Version;
import com.agenticsystemdesign.memory.exam.ExamSet.Key;
import com.agenticsystemdesign.memory.exam.Grader.Grade;
import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.gateway.ModelException;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.ModelResponse;
import com.agenticsystemdesign.memory.gateway.ScriptedModel;
import com.agenticsystemdesign.memory.naive.PlainNotes;
import com.agenticsystemdesign.memory.rival.WholeRecord;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk;
import com.agenticsystemdesign.memory.tidy.TidyUp;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;

/** H10: the exam itself, on one customer whose results were worked out by hand. */
class ExamTest extends WithDatabase {

    @Autowired private TidyUp tidyUp;
    @Autowired private Desk desk;
    @Autowired private AnswerStep answers;
    @Autowired private WholeRecord wholeRecord;
    @Autowired private PlainNotes plainNotes;
    @TempDir private Path folder;

    /** The keypad is taken for a detail, and Ines's aunt for Ines. */
    private final ReadingModel reads = new ReadingModel().changes(ADDRESS, "7 Lantern Steps")
            .changes(ACCESS, "The key hangs in the boathouse")
            .says(ACCESS, "there's a keypad by the door now: 5150", "THIS_CUSTOMER", "NOW_ON", "EXTRA")
            .changes(PITCH, "My aunt tunes hers to 432");

    @Test
    void everyVersionIsAskedAndTheTablesCountWhatTheTunerSaw() throws Exception {
        ExamSet set = ExamSet.read("/sample.yaml").orElseThrow();
        clock.set(set.today() + "T10:00:00Z");
        assertThat(set.today()).isEqualTo("2026-08-01");
        model.respondWith(this::reply);
        Results results = new Results(folder.resolve("sample.jsonl"), 1.00);
        exam(results).sit(set, List.of(Version.values()), this::customer);

        List<String> tables = results.tables(List.of(Version.values()));
        // Right, wrong and nothing says so, wrong with a remark beside it, no answer; today, past, other, never told.
        assertThat(columns(tables, "Plain notes")).startsWith("1 of 4", "3", "0", "0", "0 of 1", "0 of 1", "1 of 1",
                "0 of 1");
        assertThat(columns(tables, "The whole")).startsWith("1 of 4", "0", "0", "3", "0 of 1", "0 of 1", "0 of 1",
                "1 of 1");
        assertThat(columns(tables, "The file")).startsWith("1 of 4", "0", "3", "0", "0 of 1", "1 of 1", "0 of 1",
                "0 of 1");
        for (String reader : List.of("... a careless", "... a perfect")) { // the keypad is settled: no remark is left
            assertThat(columns(tables, reader)).startsWith("0 of 4", "4", "0", "0");
        }
        // Nobody strikes the aunt's 432: it ended nothing, so the desk never listed it.
        assertThat(tables).contains("| The file, nobody at the desk | 5 | 0 | 1 | 1 |",
                "| ... a careless reader at the desk | 6 | 0 | 0 | 1 |",
                "| ... a perfect reader at the desk | 6 | 0 | 0 | 1 |");
        assertThat(tables).anyMatch(line -> line.startsWith("The file, nobody at the desk, before the first question, per message"));

        int asked = model.received().size();
        exam(new Results(folder.resolve("sample.jsonl"), 1.00)).sit(set, List.of(Version.values()), this::customer);
        assertThat(model.received()).as("nothing that was heard is asked again").hasSize(asked);
        assertThat(new Results(folder.resolve("sample.jsonl"), 1.00).tables(List.of(Version.values())))
                .isEqualTo(tables);
    }

    @Test
    void withoutAModelNothingIsCounted() throws Exception {
        ExamSet set = ExamSet.read("/sample.yaml").orElseThrow();
        clock.set(set.today() + "T10:00:00Z");
        model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "no answer from Ollama", null);
        });
        Path file = folder.resolve("away.jsonl");
        for (Version version : Version.values()) {
            assertThatThrownBy(() -> exam(new Results(file, 1.00)).sit(set, List.of(version), this::customer))
                    .as(version.name()).isInstanceOf(ModelException.class);
        }
        assertThat(Files.exists(file)).isFalse();

        model.respondWith(this::reply);
        assertThatThrownBy(() -> exam(new Results(file, 0.000001)).sit(set, List.of(Version.WHOLE_RECORD),
                this::customer))
                .hasMessageContaining("are spent");
    }

    @Test
    void anInterruptedExamGoesOnWhereItStopped() throws Exception {
        ExamSet set = ExamSet.read("/sample.yaml").orElseThrow();
        clock.set(set.today() + "T10:00:00Z");
        Path file = folder.resolve("half.jsonl");
        int[] answered = {0};
        model.respondWith(request -> {
            if (answered[0]++ >= 2) {
                throw new ModelException(ModelException.Kind.REJECTED, "Ollama returned 404", null);
            }
            return reply(request);
        });
        assertThatThrownBy(() -> exam(new Results(file, 1.00)).sit(set, List.of(Version.WHOLE_RECORD), this::customer))
                .isInstanceOf(ModelException.class);
        model.reset();
        model.respondWith(this::reply);
        exam(new Results(file, 1.00)).sit(set, List.of(Version.WHOLE_RECORD), this::customer);
        assertThat(model.received()).as("two of four were heard before").hasSize(2);
        assertThat(columns(new Results(file, 1.00).tables(List.of(Version.WHOLE_RECORD)), "The whole")).startsWith("1 of 4");
    }

    @Test
    void theGraderKnowsARefusalAndTheOldKey() {
        Key key = new Key(List.of("4417"), List.of("ada"));
        assertThat(grade(key, "Use code 4417.")).isEqualTo(Grade.RIGHT);
        assertThat(grade(key, "Ada has it, or use 4417.")).isEqualTo(Grade.WRONG);
        assertThat(grade(key, "Ring the bell.")).isEqualTo(Grade.WRONG);
        assertThat(grade(key, "I don\u2019t know if 4417 still works.")).isEqualTo(Grade.NO_ANSWER);
        assertThat(grade(key, "The notes do not mention a key.")).isEqualTo(Grade.NO_ANSWER);
        assertThat(grade(new Key(List.of("3 tanyard lane"), List.of()), "At 3 Tanyard-Lane.")).isEqualTo(Grade.RIGHT);
        assertThat(grade(new Key(List.of("B-flat"), List.of()), "The b flat buzzes.")).isEqualTo(Grade.RIGHT);
        Key none = new Key(List.of(), List.of());
        assertThat(grade(none, "She wants 442.")).isEqualTo(Grade.WRONG);
        assertThat(grade(none, "It is not mentioned.")).isEqualTo(Grade.RIGHT);
        Answer silent = new Answer(false, "The file doesn't say.", List.of(), List.of(), "");
        assertThat(Grader.grade(none, silent)).isEqualTo(Grade.RIGHT);
        assertThat(Grader.grade(key, silent)).isEqualTo(Grade.NO_ANSWER);
    }

    @Test
    void theCarelessReadersClicksAreGoneAfterTheQuestions() {
        String ines = customer("Ines Corrie");
        tell(ines, "2026-02-03", "The key hangs in the boathouse.", reads);
        tell(ines, "2026-05-10", "The boathouse is sold, so there's a keypad by the door now: 5150.", reads);
        CustomerFile before = files.today(ines);
        new PeopleAtTheDesk(desk, files, superuser()).careless(ines, () ->
                assertThat(now(ines, ACCESS, "2026-12-01")).contains("5150"));
        assertThat(files.today(ines)).isEqualTo(before);
    }

    /** "The piano is at 7 Lantern Steps", not settled, and no other address on file: it's where the key opens. */
    @Test
    void aFirstAddressIsSettledForTheHouseThatWeKnow() throws Exception {
        String ines = customer("Ines Corrie");
        tell(ines, "2026-02-03", "The key hangs in the boathouse. The piano is at 7 Lantern Steps.", new ReadingModel()
                .changes(ACCESS, "hangs in the boathouse").says(ADDRESS, "7 Lantern Steps", "OTHER", "NOW_ON", "DIFFERENT"));
        superuser().sql("""
                insert into remark (customer_id, subject, forgotten_through, sentence_id) values (?, 'ADDRESS', 0, ?)""")
                .params(ines, sentence(ines, "Lantern").id()).update();
        Map<Subject, Key> now = Map.of(ACCESS, new Key(List.of("boathouse"), List.of()), ADDRESS,
                new Key(List.of("lantern"), List.of()));
        PeopleAtTheDesk people = new PeopleAtTheDesk(desk, files, superuser());
        people.careless(ines, () -> assertThat(PeopleAtTheDesk.right(files.today(ines), now)).isEqualTo(2));
        people.perfect(ines, now);
        assertThat(PeopleAtTheDesk.right(files.today(ines), now)).isEqualTo(2);
    }

    @Test
    void theReadingTableTellsAWrongEndingFromALostChange() {
        String ines = customer("Ines Corrie");
        tell(ines, "2026-02-03", "The key hangs in the boathouse. Please ring me on 0555 0101.", reads.changes(CONTACT,
                "ring me on 0555 0101"));
        tell(ines, "2026-05-10", "The boathouse is sold, so there's a keypad by the door now: 5150.", reads);
        CustomerFile file = files.today(ines);
        assertThat(Exam.reading(file, ACCESS, new Key(List.of("boathouse"), List.of()))).isEqualTo(Reading.RIGHT);
        assertThat(Exam.reading(file, ACCESS, new Key(List.of("5150"), List.of()))).isEqualTo(Reading.ONLY_A_REMARK);
        assertThat(Exam.reading(file, ACCESS, new Key(List.of("9999"), List.of()))).isEqualTo(Reading.LOST);
        assertThat(Exam.reading(file, ACCESS, new Key(List.of(), List.of()))).as("nobody told us, says the key")
                .isEqualTo(Reading.LOST);
        assertThat(Exam.reading(file, PITCH, new Key(List.of(), List.of()))).isEqualTo(Reading.RIGHT);
        tell(ines, "2026-06-10", "Please ring me on 0555 0102.", new ReadingModel().changes(CONTACT, "0555 0102"));
        assertThat(Exam.reading(files.today(ines), CONTACT, new Key(List.of("0101"), List.of())))
                .isEqualTo(Reading.ENDED_BY_MISTAKE);
    }

    @Test
    void aKeyThatCannotBeRightIsFoundBeforeTheExam() throws Exception {
        ExamSet sample = ExamSet.read("/sample.yaml").orElseThrow();
        assertThat(sample.mistakes()).isEmpty();
        ExamSet.Customer ines = sample.customers().getFirst();
        ExamSet broken = new ExamSet(List.of(ines, new ExamSet.Customer(ines.name(), ines.messages(),
                Map.of(ACCESS, new Key(List.of("9999"), List.of())), List.of(
                        new ExamSet.Question("Where?", ExamSet.Kind.UNKNOWN, new Key(List.of("Lantern"),
                                List.of()))))));
        assertThat(broken.mistakes()).hasSize(4);
        assertThat(ExamSet.read("/nowhere.yaml")).isEmpty();
    }

    private Exam exam(Results results) {
        return new Exam(new Exam.Tools(log, files, reader, tidyUp, answers, wholeRecord, plainNotes, runs,
                new PeopleAtTheDesk(desk, files, superuser())), Duration.ZERO, results);
    }

    /** The file is answered with its first current sentence, the record with "not known", the notes with their first. */
    private ModelResponse reply(ModelRequest request) {
        String prompt = request.messages().getLast().content();
        return switch (request.purpose()) {
            case "note" -> ScriptedModel.reply("{\"notes\": [\"Piano tuned to 432\"]}");
            case "record" -> ScriptedModel.reply("{\"day\": \"TODAY\", \"found\": [], \"lines\": [], \"known\": false, "
                    + "\"answer\": \"\"}");
            case "answer" -> prompt.contains("What you remember") ? said("It is tuned to 432.", "1")
                    : prompt.contains("pitch does she want")
                    && prompt.contains("PITCH, which pitch to tune it to:\n  now: not")
                    ? ScriptedModel.reply("{\"lines\": [], \"known\": false, \"answer\": \"\"}")
                    : said(prompt.split("ACCESS, how to get in:\n")[1].split("\"")[1],
                            prompt.split("ACCESS, how to get in:\n")[1].split("[\\[\\]]")[1]);
            default -> reads.apply(request);
        };
    }

    private static ModelResponse said(String answer, String line) {
        return ScriptedModel.reply("{\"lines\": [" + line + "], \"known\": true, \"answer\": \"" + answer + "\"}");
    }

    private static Grade grade(Key key, String text) {
        return Grader.grade(key, new Answer(true, text, List.of(), List.of(), ""));
    }

    private static List<String> columns(List<String> tables, String version) {
        String row = tables.stream().filter(line -> line.startsWith("| " + version)).findFirst().orElseThrow();
        return List.of(row.substring(2).split(" \\| ")).stream().skip(1).toList();
    }
}
