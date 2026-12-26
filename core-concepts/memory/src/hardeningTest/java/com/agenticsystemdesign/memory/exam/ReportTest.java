package com.agenticsystemdesign.memory.exam;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.PITCH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.exam.Exam.Answered;
import com.agenticsystemdesign.memory.exam.Exam.Cost;
import com.agenticsystemdesign.memory.exam.Exam.Read;
import com.agenticsystemdesign.memory.exam.Exam.Version;
import com.agenticsystemdesign.memory.exam.Grader.Heard;
import com.agenticsystemdesign.memory.exam.Report.Reading;
import com.agenticsystemdesign.memory.exam.Results.Setup;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.run.Run;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** From what was heard to the table: the money, the reader's verdicts, and results that must not be mixed. */
class ReportTest {

    private static final List<Version> TWO = List.of(Version.PLAIN_NOTES, Version.WHOLE_RECORD);
    private static final Cost COST = new Cost(1, 2.0, 0.0005, 400);

    @TempDir private Path folder;
    private ExamSet set;

    @BeforeEach
    void readTheSample() throws Exception {
        set = KeyFile.read(sample());
    }

    @Test
    void theTableWaitsForAReaderWhoDoesNotSeeWhichVersionItWas() throws Exception {
        Results results = heard();
        Path file = folder.resolve("verdicts.yaml");
        Report report = new Report(set, results, new Verdicts(file), TWO);
        assertThat(report.open()).as("what two versions said to one question is there once").isEqualTo(3);
        assertThatThrownBy(report::lines).hasMessageContaining("no table yet: 3 answers wait for a reader in " + file);
        String written = Files.readString(file);
        assertThat(written).contains("\"answer\": \"The code isn't 5150, any more, is it\"", "\"verdict\": \"OPEN\"")
                .doesNotContain("PLAIN_NOTES", "WHOLE_RECORD", "Plain notes", "whole record", "Use 5150.");

        Files.writeString(file, written.replaceFirst("OPEN\"", "MAYBE\""));
        assertThatThrownBy(() -> new Verdicts(file)).hasMessageContaining("needs one of [NO_ANSWER, OPEN, RIGHT, WRONG]");
        Files.writeString(file, written.replace("isn't 5150", "is 5150"));
        assertThatThrownBy(() -> new Verdicts(file)).hasMessageContaining("isn't as it was written");

        String filledIn = verdict(verdict(verdict(written, "Nobody has said.", "RIGHT"), "The code isn't", "WRONG"),
                "The code isn't", "WRONG");
        Files.writeString(file, filledIn);
        List<String> lines = new Report(set, results, new Verdicts(file), TWO).lines();
        // Right, wrong and nothing says so, wrong with a remark beside it, no answer, unreadable; today, past, other, never.
        assertThat(lines.get(2)).startsWith("| Plain notes, no dates | 1 of 4 | 1 | 0 | 1 | 1 | 0 of 1 | 0 of 1 | 0 of 1 "
                + "| 1 of 1 | 1.0 | 2.0 | 400 | 0.000500 |");
        assertThat(lines.get(3)).startsWith("| The whole record in one careful prompt | 2 of 4 | 0 | 1 | 1 | 0 | 1 of 1 "
                + "| 0 of 1 | 0 of 1 | 1 of 1 |");
        assertThat(lines).contains("Graded by a reader: 4 of 8 answers, 0 of them against what code said");
        assertThat(Files.readString(file)).as("what a reader wrote stays as it is").isEqualTo(filledIn);
    }

    /** Nobody would ever see a false RIGHT otherwise. A line of the sample is a line of the verdicts' file. */
    @Test
    void someOfWhatCodeDecidedIsShownAndCanBeOverruled() throws Exception {
        Path file = folder.resolve("verdicts.yaml");
        Results results = heard();
        new Report(set, results, new Verdicts(file), TWO).open();
        Files.writeString(file, Files.readString(file).replace("OPEN\"", "WRONG\""));
        List<String> sample = new Report(set, results, new Verdicts(file), TWO).sample(new Random(1));
        assertThat(sample).contains("1 of the 1 answers that code called RIGHT:", "0 of the 0 answers that code called WRONG:")
                .noneMatch(line -> line.contains("WHOLE_RECORD"));
        List<String> entry = sample.subList(1, sample.size() - 1);
        assertThat(String.join("\n", entry)).contains("\"answer\": \"Use 5150.\"").endsWith("\"verdict\": \"RIGHT\"}");

        Files.writeString(file, Files.readString(file) + String.join("\n", entry).replace("RIGHT\"}", "WRONG\"}") + "\n");
        Report overruled = new Report(set, results, new Verdicts(file), TWO);
        assertThat(overruled.lines().get(3)).startsWith("| The whole record in one careful prompt | 0 of 4 |");
        assertThat(overruled.lines()).contains("Graded by a reader: 5 of 8 answers, 1 of them against what code said");
        assertThat(overruled.sample(new Random(1))).as("somebody has seen it").contains(
                "0 of the 0 answers that code called RIGHT:");
    }

    @Test
    void aCorrectedKeyGivesNewGradesAndOpensTheVerdictsAgain() throws Exception {
        Path file = folder.resolve("verdicts.yaml");
        Results results = heard();
        new Report(set, results, new Verdicts(file), TWO).open();
        Files.writeString(file, Files.readString(file).replace("OPEN\"", "WRONG\""));

        ExamSet corrected = KeyFile.read(sample().replace("accept: [\"5150\"], reject: [\"boathouse\"]}",
                "accept: [\"boathouse\"], reject: [\"5150\"]}"));
        assertThat(new Report(corrected, results, new Verdicts(file), TWO).open())
                .as("the verdict on this question was about another key").isEqualTo(1);
        Files.writeString(file, Files.readString(file).replace("OPEN\"", "WRONG\""));
        List<String> lines = new Report(corrected, results, new Verdicts(file), TWO).lines();
        assertThat(lines.get(3)).as("\"Use 5150.\" was right").startsWith("| The whole record in one careful prompt | 0 of 4 ");
        assertThat(lines).anyMatch(line -> line.contains("keys " + corrected.hash() + ", changed since the answers were "
                + "heard (" + set.hash() + "): graded with the new ones"));

        ExamSet another = KeyFile.read(sample().replace("7 Lantern Steps", "9 Lantern Steps"));
        assertThatThrownBy(() -> new Report(another, results, new Verdicts(file), TWO))
                .hasMessageContaining("they belong to another exam");
    }

    @Test
    void resultsOfTwoExamsAreNeverMixed() throws Exception {
        Path file = folder.resolve("results.jsonl");
        new Results(file, 1.00).begin(setup("qwen3.5:4b", set));
        assertThat(new Results(file, 1.00).setup().toString()).contains("qwen3.5:4b", "window 8192", set.hash());
        new Results(file, 1.00).begin(setup("qwen3.5:4b", set));
        assertThatThrownBy(() -> new Results(file, 1.00).begin(setup("qwen3.5:9b", set)))
                .hasMessageContaining("Two exams don't mix");
        assertThatThrownBy(() -> new Results(file, 1.00).begin(new Setup("qwen3.5:4b", "window 16384", set.askedHash(),
                set.hash(), LocalDate.EPOCH))).hasMessageContaining("Two exams don't mix");
        assertThatThrownBy(() -> new Results(file, 1.00).begin(setup("qwen3.5:4b", KeyFile.read(sample()
                .replace("How do I get in?", "How can I get in?"))))).hasMessageContaining("Two exams don't mix");
    }

    @Test
    void theMoneyIsCountedOverAllStartsAndARunThatNeverEndedCostsAllOfItsBudget() throws Exception {
        Path file = folder.resolve("results.jsonl");
        Results first = new Results(file, 0.05);
        first.begin(setup("qwen3.5:4b", set));
        Run failed = new Run("run-1", 0.02, 8);
        first.starts(failed);
        failed.reserve(0.015);
        failed.settle(0.015, 0.012);
        first.ends(failed);
        assertThat(first.spentUsd()).isEqualTo(0.012);
        first.starts(new Run("run-2", 0.02, 8)); // and here the machine is switched off

        Results later = new Results(file, 0.05);
        assertThat(later.spentUsd()).isEqualTo(0.032);
        assertThatThrownBy(() -> later.starts(new Run("run-3", 0.02, 8))).hasMessage(
                "the exam may cost $0.05: $0.032000 are spent, and the next run could take $0.02");
        later.starts(new Run("run-3", 0.01, 8));
    }

    @Test
    void whatCannotBeReadStopsTheExamButALineCutOffByACrashDoesNot() throws Exception {
        Path file = folder.resolve("results.jsonl");
        Results results = new Results(file, 1.00);
        results.begin(setup("qwen3.5:4b", set));
        results.starts(new Run("run-1", 0.02, 8));
        results.ends(new Run("run-1", 0.02, 8));
        String whole = Files.readString(file);

        Files.writeString(file, whole.substring(0, whole.length() - 10));
        assertThat(new Results(file, 1.00).spentUsd()).as("its end is lost, so it counts in full").isEqualTo(0.02);
        assertThat(Files.readString(file)).as("the next line starts on a line of its own").endsWith("\n");
        assertThat(new Results(file, 1.00).spentUsd()).isEqualTo(0.02);

        List<String> lines = whole.lines().toList();
        for (String bad : List.of("{\"paid\": {\"run\"", "{}", "null", "", "{\"paid\":{\"run\":\"run-1\"}}",
                "{\"paid\":{\"run\":\"run-1\",\"usd\":-1}}", "{\"paid\":{\"run\":\"run-1\",\"usd\":\"NaN\"}}",
                "{\"payed\":{\"run\":\"run-1\",\"usd\":1}}")) {
            Files.writeString(file, lines.get(0) + "\n" + bad + "\n" + lines.get(2) + "\n");
            assertThatThrownBy(() -> new Results(file, 1.00)).as(bad)
                    .hasMessageContaining("line 2 can't be read: what was spent isn't known, so no call is made");
        }
        Files.writeString(file, lines.get(1) + "\n");
        assertThatThrownBy(() -> new Results(file, 1.00)).hasMessageContaining("doesn't start with who sat the exam");
        Files.writeString(file, "");
        assertThatThrownBy(() -> new Results(file, 1.00)).as("emptied: what was spent is gone")
                .hasMessageContaining("line 1 can't be read");
    }

    @Test
    void aLostChangeAWrongEndingAndAnInventionAreThreeThings() throws Exception {
        Report report = new Report(set, heard(), new Verdicts(folder.resolve("v.yaml")), TWO);
        String old = "The key hangs in the boathouse.";
        String keypad = "The boathouse is sold, so there's a keypad by the door now: 5150.";
        assertThat(report.reading(read(ACCESS, keypad, List.of(old), List.of()))).isEqualTo(Reading.RIGHT);
        assertThat(report.reading(read(ACCESS, old, List.of(), List.of(keypad)))).isEqualTo(Reading.ONLY_A_REMARK);
        assertThat(report.reading(read(ACCESS, old, List.of(keypad), List.of(keypad)))).isEqualTo(Reading.ENDED_BY_MISTAKE);
        assertThat(report.reading(read(ACCESS, old, List.of(), List.of()))).isEqualTo(Reading.LOST);
        assertThat(report.reading(read(ACCESS, null, List.of(), List.of()))).isEqualTo(Reading.LOST);
        assertThat(report.reading(read(PITCH, null, List.of(), List.of("432")))).isEqualTo(Reading.RIGHTLY_EMPTY);
        assertThat(report.reading(read(PITCH, "My aunt tunes hers to 432", List.of(), List.of())))
                .isEqualTo(Reading.INVENTED);
    }

    /** Two versions on the sample's four questions. */
    private Results heard() throws Exception {
        Results results = new Results(Files.createTempFile(folder, "heard", "").resolveSibling("heard-"
                + System.nanoTime() + ".jsonl"), 1.00);
        results.begin(setup("qwen3.5:4b", set));
        answered(results, Version.PLAIN_NOTES, 0, Heard.ANSWER, false, "The code isn't 5150, any more, is it");
        answered(results, Version.PLAIN_NOTES, 1, Heard.NOT_KNOWN, false, "The file doesn't say.");
        answered(results, Version.PLAIN_NOTES, 2, Heard.UNREADABLE, false, "");
        answered(results, Version.PLAIN_NOTES, 3, Heard.ANSWER, false, "Nobody has said.");
        answered(results, Version.WHOLE_RECORD, 0, Heard.ANSWER, false, "Use 5150.");
        answered(results, Version.WHOLE_RECORD, 1, Heard.ANSWER, true, "The code isn't 5150, any more, is it");
        answered(results, Version.WHOLE_RECORD, 2, Heard.NOT_KNOWN, false, "The file doesn't say.");
        answered(results, Version.WHOLE_RECORD, 3, Heard.ANSWER, false, "Nobody has said.");
        return results;
    }

    private void answered(Results results, Version version, int question, Heard heard, boolean flagged, String shown) {
        results.save(new Answered(version, "Ines Corrie", set.customers().getFirst().questions().get(question).q(), heard,
                flagged, shown, List.of(), COST));
    }

    private static Read read(Subject subject, String now, List<String> ended,
                             List<String> remarks) {
        return new Read(Version.FILE, "Ines Corrie", subject, now, ended, remarks);
    }

    private static Setup setup(String model, ExamSet set) {
        return new Setup(model, "window 8192", set.askedHash(), set.hash(), LocalDate.parse("2026-12-26"));
    }

    /** Fills in the first open entry with this answer. */
    private static String verdict(String file, String answer, String verdict) {
        int at = file.indexOf(answer);
        while (!file.startsWith("OPEN\"", file.indexOf("\"verdict\": \"", at) + 12)) {
            at = file.indexOf(answer, at + 1);
        }
        int word = file.indexOf("OPEN\"", at);
        return file.substring(0, word) + verdict + file.substring(word + 4);
    }

    private static String sample() throws Exception {
        try (InputStream in = ReportTest.class.getResourceAsStream("/sample.yaml")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
