package com.agenticsystemdesign.memory.exam;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.ADDRESS;
import static com.agenticsystemdesign.memory.file.Subject.PITCH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.offset;

import com.agenticsystemdesign.memory.answer.Answer;
import com.agenticsystemdesign.memory.answer.AnswerStep;
import com.agenticsystemdesign.memory.exam.Exam.Version;
import com.agenticsystemdesign.memory.gateway.ModelException;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.ModelResponse;
import com.agenticsystemdesign.memory.gateway.ScriptedModel;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.naive.PlainNotes;
import com.agenticsystemdesign.memory.rival.WholeRecord;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk;
import com.agenticsystemdesign.memory.tidy.DeskList;
import com.agenticsystemdesign.memory.tidy.TidyUp;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;

/** H10: the exam itself, on one customer whose results were worked out by hand. */
class ExamTest extends WithDatabase {

    private static final List<Version> ALL = List.of(Version.values());

    @Autowired private TidyUp tidyUp;
    @Autowired private Desk desk;
    @Autowired private DeskList deskList;
    @Autowired private AnswerStep answers;
    @Autowired private WholeRecord wholeRecord;
    @Autowired private PlainNotes plainNotes;
    @TempDir private Path folder;
    private ExamSet set;

    /** The keypad is taken for a detail, and Ines's aunt for Ines. */
    private final ReadingModel reads = new ReadingModel().changes(ADDRESS, "7 Lantern Steps")
            .changes(ACCESS, "The key hangs in the boathouse")
            .says(ACCESS, "there's a keypad by the door now: 5150", "THIS_CUSTOMER", "NOW_ON", "EXTRA")
            .changes(PITCH, "My aunt tunes hers to 432");

    @BeforeEach
    void readTheSample() throws Exception {
        set = ExamSet.read("/sample.yaml").orElseThrow();
        clock.set(set.today() + "T10:00:00Z");
        model.respondWith(this::reply);
    }

    @Test
    void everyVersionIsAskedAndTheTablesCountWhatTheTunerSaw() throws Exception {
        assertThat(set.today()).isEqualTo("2026-08-01");
        Path file = folder.resolve("sample.jsonl");
        Path verdicts = folder.resolve("verdicts.yaml");
        sit(new Results(file, 1.00), ALL);
        Report waiting = new Report(set, new Results(file, 1.00), new Verdicts(verdicts), ALL);
        // "It is tuned to 432" to four questions, the keypad's sentence to four, the boathouse's to the last two.
        assertThat(waiting.open()).isEqualTo(10);
        String[] entries = Files.readString(verdicts).split("(?m)^- ");
        for (int i = 1; i < entries.length; i++) {
            boolean right = entries[i].contains("keypad") && entries[i].contains("How do I get in?")
                    || entries[i].contains("tuned to 432") && entries[i].contains("her aunt?");
            entries[i] = entries[i].replace("OPEN", right ? "RIGHT" : "WRONG");
        }
        Files.writeString(verdicts, String.join("- ", entries));

        List<String> tables = new Report(set, new Results(file, 1.00), new Verdicts(verdicts), ALL).lines();
        // Right, wrong and nothing says so, wrong with a remark beside it, no answer, unreadable; today, past, other, never.
        assertThat(columns(tables, "Plain notes")).startsWith("1 of 4", "3", "0", "0", "0", "0 of 1", "0 of 1", "1 of 1",
                "0 of 1");
        assertThat(columns(tables, "The whole")).startsWith("1 of 4", "0", "0", "3", "0", "0 of 1", "0 of 1", "0 of 1",
                "1 of 1");
        assertThat(columns(tables, "The file")).startsWith("1 of 4", "0", "3", "0", "0", "0 of 1", "1 of 1", "0 of 1",
                "0 of 1");
        for (String reader : List.of("... a careless", "... a perfect")) { // the keypad is settled: no remark is left
            assertThat(columns(tables, reader)).startsWith("1 of 4", "3", "0", "0", "0", "1 of 1");
        }
        // Nobody strikes the aunt's 432: it ended nothing, so the desk never listed it.
        assertThat(tables).contains("| The file, nobody at the desk | 1 | 0 | 1 | 0 | 4 | 1 |",
                "| ... a careless reader at the desk | 2 | 0 | 0 | 0 | 4 | 1 |",
                "| ... a perfect reader at the desk | 2 | 0 | 0 | 0 | 4 | 1 |");
        assertThat(tables).anyMatch(line -> line.startsWith("The file, nobody at the desk, before the first question, per "
                + "message") && line.endsWith("0 of 4 messages are missing, because the reply was unreadable"));

        int asked = model.received().size();
        sit(new Results(file, 1.00), ALL);
        assertThat(model.received()).as("nothing that was heard is asked again").hasSize(asked);
    }

    /** A model that answers rubbish used to be right about everything that nobody told us. */
    @Test
    void aModelThatNobodyCanReadIsRightAboutNothing() throws Exception {
        int row = 0;
        for (String rubbish : List.of("?", "", "{\"lines\": [1")) {
            model.respondWith(request -> ScriptedModel.reply(rubbish));
            Results results = new Results(folder.resolve("rubbish" + row + ".jsonl"), 1.00);
            sit(results, ALL);
            List<String> tables = new Report(set, results, new Verdicts(folder.resolve("none.yaml")), ALL).lines();
            for (Version version : ALL) {
                assertThat(columns(tables, version.title)).as(version + " on " + rubbish).startsWith("0 of 4", "0", "0", "0",
                        "4", "0 of 1", "0 of 1", "0 of 1", "0 of 1");
            }
            assertThat(tables.stream().filter(line -> line.endsWith("4 of 4 messages are missing, because the reply was "
                    + "unreadable"))).as("the notes, and the file").hasSize(2);
            row++;
        }
    }

    @Test
    void withoutAModelNothingIsCountedButTheMoney() throws Exception {
        model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "no answer from Ollama", null);
        });
        for (Version version : ALL) {
            Path file = folder.resolve(version + ".jsonl");
            assertThatThrownBy(() -> sit(new Results(file, 1.00), List.of(version))).as(version.name())
                    .isInstanceOf(ModelException.class);
            Results after = new Results(file, 1.00);
            assertThat(after.answers(version)).isEmpty();
            assertThat(after.prepared(version)).isEmpty();
            assertThat(after.spentUsd()).as("a call lost on the way isn't free").isPositive();
        }
    }

    /** Reading a customer and failing late, again and again: nothing is saved, and it used to be free. */
    @Test
    void aStartThatFailsStillSpendsTheExamsMoney() throws Exception {
        Path file = folder.resolve("cap.jsonl");
        model.respondWith(request -> {
            if (request.purpose().equals("copy") && request.messages().getLast().content().contains("brother")) {
                throw new ModelException(ModelException.Kind.REJECTED, "Ollama returned 400", null);
            }
            return reply(request);
        });
        assertThatThrownBy(() -> sit(new Results(file, 0.0201), List.of(Version.FILE))).isInstanceOf(ModelException.class);
        double spent = new Results(file, 0.0201).spentUsd();
        assertThat(spent).isGreaterThan(0.0001);
        int asked = model.received().size();
        assertThatThrownBy(() -> sit(new Results(file, 0.0201), List.of(Version.FILE)))
                .hasMessageStartingWith("the exam may cost $0.02");
        assertThat(model.received()).as("no call is made").hasSize(asked);
    }

    @Test
    void anInterruptedExamGoesOnWhereItStopped() throws Exception {
        Path file = folder.resolve("half.jsonl");
        int[] answered = {0};
        model.respondWith(request -> {
            if (answered[0]++ >= 2) {
                throw new ModelException(ModelException.Kind.REJECTED, "Ollama returned 404", null);
            }
            return reply(request);
        });
        assertThatThrownBy(() -> sit(new Results(file, 1.00), List.of(Version.WHOLE_RECORD)))
                .isInstanceOf(ModelException.class);
        assertThat(model.received()).as("what was refused isn't sent again").hasSize(3);
        model.reset();
        model.respondWith(this::reply);
        sit(new Results(file, 1.00), List.of(Version.WHOLE_RECORD));
        assertThat(model.received()).as("two of four were heard before").hasSize(2);
        assertThat(new Results(file, 1.00).answers(Version.WHOLE_RECORD)).hasSize(4);

        Path read = folder.resolve("read.jsonl");
        model.respondWith(request -> {
            if (request.purpose().equals("answer")) {
                throw new ModelException(ModelException.Kind.REJECTED, "Ollama returned 404", null);
            }
            return reply(request);
        });
        assertThatThrownBy(() -> sit(new Results(read, 1.00), List.of(Version.FILE))).isInstanceOf(ModelException.class);
        model.respondWith(this::reply);
        sit(new Results(read, 1.00), List.of(Version.FILE));
        assertThat(new Results(read, 1.00).read(Version.FILE)).as("a file that was read twice counts once").hasSize(7);
        assertThat(new Results(read, 1.00).prepared(Version.FILE)).hasSize(1);
    }

    /** The gateway tries three times. Then the exam waits, and asks again: one bad minute doesn't cost a day's run. */
    @Test
    void anOutageIsWaitedOutAndEverythingItCostIsCounted() throws Exception {
        ModelException away = new ModelException(ModelException.Kind.RETRYABLE, "no answer from Ollama", null);
        model.enqueueFailure(away).enqueueFailure(away).enqueueFailure(away).enqueue(request -> {
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return reply(request);
        });
        Results results = new Results(folder.resolve("outage.jsonl"), 1.00);
        sit(results, List.of(Version.WHOLE_RECORD));
        Exam.Cost first = results.answers(Version.WHOLE_RECORD).getFirst().cost();
        Exam.Cost second = results.answers(Version.WHOLE_RECORD).get(1).cost();
        assertThat(first.calls()).isEqualTo(4);
        assertThat(first.seconds()).isGreaterThanOrEqualTo(0.03).isLessThan(5);
        assertThat(second.calls()).isEqualTo(1);
        assertThat(second.inputTokens()).as("a rival's prompt has a few hundred").isBetween(300L, 1_500L);
        assertThat(first.usd()).isGreaterThan(3 * second.usd());
        assertThat(results.spentUsd()).isCloseTo(results.answers(Version.WHOLE_RECORD).stream().mapToDouble(one ->
                one.cost().usd()).sum(), offset(1e-9));
    }

    @Test
    void thePlainNotesAreAskedWithEveryNote() throws Exception {
        int[] note = {0};
        model.respondWith(request -> request.purpose().equals("note")
                ? ScriptedModel.reply("{\"notes\": [\"note " + ++note[0] + "\"]}") : reply(request));
        sit(new Results(folder.resolve("notes.jsonl"), 1.00), List.of(Version.PLAIN_NOTES));
        assertThat(model.received().getLast().messages().getLast().content()).contains(
                "What you remember about the customer:\n[1] note 1\n[2] note 2\n[3] note 3\n[4] note 4\n");
    }

    /** What the tuner may notice: the desk has something open on what the answer rests on. */
    @Test
    void anAnswerThatRestsOnARemarkIsFlagged() {
        String ines = customer("Ines Corrie");
        tell(ines, "2026-02-03", "The key hangs in the boathouse. The piano is at 7 Lantern Steps.", reads);
        tell(ines, "2026-05-10", "The boathouse is sold, so there's a keypad by the door now: 5150.", reads);
        tell(ines, "2026-06-01", "The lamp in the hall is broken.", reads);
        assertThat(isFlagged(ines, "hangs")).as("a fact with a remark beside it").isTrue();
        assertThat(isFlagged(ines, "keypad")).as("the remark itself").isTrue();
        assertThat(isFlagged(ines, "Lantern")).isFalse();
        assertThat(isFlagged(ines, "lamp")).as("a line that nothing points at: nothing says so").isFalse();
    }

    private boolean isFlagged(String customer, String words) {
        Sentence cited = sentence(customer, words);
        return Exam.isFlagged(files.today(customer), new Answer(true, "x", List.of(cited), List.of(), ""));
    }

    private void sit(Results results, List<Version> versions) {
        new Exam(new Exam.Tools(log, files, reader, tidyUp, answers, wholeRecord, plainNotes, runs,
                new PeopleAtTheDesk(desk, deskList, files, superuser())), Duration.ZERO, results).sit(set,
                        new Results.Setup("scripted", "none", set.askedHash(), set.hash(), LocalDate.parse("2026-12-26")),
                        versions, this::customer);
    }

    /** The file is answered with its first current sentence, the record with "not known", the notes with their first. */
    private ModelResponse reply(ModelRequest request) {
        String prompt = request.messages().getLast().content();
        return switch (request.purpose()) {
            case "note" -> ScriptedModel.reply("{\"notes\": [\"Piano tuned to 432\"]}");
            case "record" -> ScriptedModel.reply("{\"day\": \"TODAY\", \"found\": [], \"lines\": [], \"known\": false, "
                    + "\"answer\": \"\"}");
            case "answer" -> prompt.contains("What you remember") ? said("It is tuned to 432.", "1")
                    : said(prompt.split("ACCESS, how to get in:\n")[1].split("\"")[1],
                            prompt.split("ACCESS, how to get in:\n")[1].split("[\\[\\]]")[1]);
            default -> reads.apply(request);
        };
    }

    private static ModelResponse said(String answer, String line) {
        return ScriptedModel.reply("{\"lines\": [" + line + "], \"known\": true, \"answer\": \"" + answer + "\"}");
    }

    private static List<String> columns(List<String> tables, String version) {
        String row = tables.stream().filter(line -> line.startsWith("| " + version)).findFirst().orElseThrow();
        return List.of(row.substring(2).split(" \\| ")).stream().skip(1).toList();
    }
}
