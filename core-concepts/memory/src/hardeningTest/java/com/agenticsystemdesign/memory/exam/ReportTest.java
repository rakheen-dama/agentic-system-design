package com.agenticsystemdesign.memory.exam;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.PARKING;
import static com.agenticsystemdesign.memory.file.Subject.PITCH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.exam.Exam.Answered;
import com.agenticsystemdesign.memory.exam.Exam.Cost;
import com.agenticsystemdesign.memory.exam.Exam.Read;
import com.agenticsystemdesign.memory.exam.Exam.Version;
import com.agenticsystemdesign.memory.exam.ExamSet.Question;
import com.agenticsystemdesign.memory.exam.Grader.Heard;
import com.agenticsystemdesign.memory.exam.Report.Reading;
import com.agenticsystemdesign.memory.exam.Results.Setup;
import com.agenticsystemdesign.memory.exam.Verdicts.Entry;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.run.Run;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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
        Results results = heard(TWO);
        Path file = folder.resolve("verdicts.yaml");
        Report report = new Report(set, results, new Verdicts(file), TWO);
        assertThat(report.open()).as("what two versions said to one question is there once").isEqualTo(4);
        assertThat(report.lines()).endsWith(Report.BLIND_UNTIL_HERE, "No table yet: 4 answers wait for a reader in " + file)
                .noneMatch(ReportTest::namesAVersion);
        String written = Files.readString(file);
        assertThat(written).startsWith("# What the tuner was told.").contains("\"answer\": \"Use 5150.\"",
                "\"verdict\": \"OPEN\"").matches(text -> text.lines().noneMatch(ReportTest::namesAVersion));

        // A second name for the file as it is: had it been written over in place, a crash could have cost the verdicts.
        Path before = Files.createLink(folder.resolve("before.yaml"), file);
        Verdicts more = new Verdicts(file);
        Question first = set.customers().getFirst().questions().getFirst();
        more.ask(List.of(Entry.open(results.answers(Version.PLAIN_NOTES).getFirst(),
                new Question("Another?", first.kind(), first.key()))), set.today());
        assertThat(Files.readString(before)).isEqualTo(written);
        assertThat(Files.readString(file)).contains("Another?");
        assertThat(folder.resolve("verdicts.yaml.new")).doesNotExist();

        Files.writeString(file, written.replaceFirst("OPEN\"", "MAYBE\""));
        assertThatThrownBy(() -> new Verdicts(file)).hasMessageContaining("needs one of [NO_ANSWER, OPEN, RIGHT, WRONG]");
        Files.writeString(file, written.replace("isn't 5150", "is 5150"));
        assertThatThrownBy(() -> new Verdicts(file)).hasMessageContaining("isn't as it was written");

        Files.writeString(file, judged(written));
        List<String> lines = new Report(set, results, new Verdicts(file), TWO).lines();
        // Right, wrong and nothing says so, wrong with a remark beside it, no answer, unreadable; today, past, other,
        // we don't know.
        assertThat(lines).anyMatch(line -> line.startsWith("| Plain notes, no dates | 1 of 4 | 1 | 0 | 1 | 1 | 0 of 1 "
                + "| 0 of 1 | 0 of 1 | 1 of 1 | 1.0 | 2.0 | 400 | 0.000500 |"));
        assertThat(lines).anyMatch(line -> line.startsWith("| The whole record in one careful prompt | 2 of 4 | 0 | 1 | 1 "
                + "| 0 | 1 of 1 | 0 of 1 | 0 of 1 | 1 of 1 |"));
        assertThat(lines).contains("Judged by a reader: 5 of 8 answers. Verdicts at odds with the key's fragments: 1");
        assertThat(Files.readString(file)).as("what a reader wrote stays as it is").isEqualTo(judged(written));
    }

    /** "Until the end of May": a reader has to know whether that is over. */
    @Test
    void theReadersFileSaysWhichDayItIs() throws Exception {
        assertThat(readersFile()).startsWith("# What the tuner was told. Today is 1 August 2026.\n");
    }

    /** "There is a code" is true, and nobody gets in with it. */
    @Test
    void theReadersFileSaysWhatATrueAnswerThatDoesNotHelpIs() throws Exception {
        String oneLine = readersFile().replaceAll("\n# *", " ");
        assertThat(oneLine.substring(oneLine.indexOf("NO_ANSWER "))).contains(
                "true, but leaves the tuner without what was asked: \"There is a code\"");
        assertThat(oneLine).as("it may be an agent").doesNotContain("person");
    }

    private String readersFile() throws Exception {
        Path file = folder.resolve("verdicts.yaml");
        new Report(set, heard(TWO), new Verdicts(file), TWO).open();
        return Files.readString(file);
    }

    /** In the order in which they were heard, a reader would see where one version ends and the next begins. */
    @Test
    void theOrderOfTheReadersFileSaysNothingAboutTheVersions() throws Exception {
        Path one = folder.resolve("one.yaml");
        Path other = folder.resolve("other.yaml");
        List<Version> reversed = TWO.reversed();
        new Report(set, heard(TWO), new Verdicts(one), TWO).open();
        new Report(set, heard(reversed), new Verdicts(other), reversed).open();
        assertThat(Files.readString(one)).isEqualTo(Files.readString(other));
        assertThat(Files.readString(one).lines().filter(line -> line.startsWith("- {\"id\""))).hasSize(4).isSorted();

        // The second model's answers come later, and stand between the others.
        Path later = folder.resolve("later.yaml");
        for (Version version : TWO) {
            new Report(set, heard(TWO), new Verdicts(later), List.of(version)).open();
        }
        assertThat(Files.readString(later)).isEqualTo(Files.readString(one));
    }

    /** What nobody has read, and where a reader may have slipped, is looked at before a line names a version. */
    @Test
    void whatCodeGradedAndOddVerdictsAreShownBeforeAnyVersionIsNamed() throws Exception {
        Path file = folder.resolve("verdicts.yaml");
        Results results = heard(TWO);
        results.save(new Read(Version.FILE, "Ines Corrie", ACCESS, "The key hangs in the boathouse.", List.of(), List.of()));
        results.save(new Read(Version.FILE_PERFECT, "Ines Corrie", PARKING, null, List.of(), List.of()));
        List<Version> four = List.of(Version.PLAIN_NOTES, Version.WHOLE_RECORD, Version.FILE, Version.FILE_PERFECT);
        new Report(set, results, new Verdicts(file), four).open();
        Files.writeString(file, judged(Files.readString(file)));
        List<String> lines = new Report(set, results, new Verdicts(file), four).lines();

        List<String> blind = lines.subList(0, lines.indexOf(Report.BLIND_UNTIL_HERE));
        assertThat(blind).noneMatch(ReportTest::namesAVersion);
        assertThat(lines.subList(blind.size(), lines.size())).anyMatch(ReportTest::namesAVersion);
        assertThat(blind).contains(
                "  NO_ANSWER: Ines Corrie, \"Where was the key in March?\" ([boathouse] and not [5150]): NOT_KNOWN",
                "  UNREADABLE: Ines Corrie, \"What did she say about her aunt?\" ([432]): UNREADABLE",
                "  WRONG: Ines Corrie, ACCESS ([5150] and not [hangs]): The key hangs in the boathouse.",
                "  EMPTY: Ines Corrie, PARKING (gone, as in [built over]): not known");
        assertThat(String.join("\n", blind)).as("the one verdict that 5150 speaks against").contains("Verdicts at odds")
                .containsOnlyOnce("- {\"id\"").endsWith("\"answer\": \"The code isn't 5150, any more, is it\",\n"
                        + "   \"verdict\": \"WRONG\"}");
    }

    @Test
    void nobodyCanMakeAFailedReplyRight() throws Exception {
        Path file = folder.resolve("verdicts.yaml");
        Results results = heard(TWO);
        new Report(set, results, new Verdicts(file), TWO).open();
        Question aunt = set.customers().getFirst().questions().get(2);
        Entry byHand = Entry.open(results.answers(Version.PLAIN_NOTES).get(2), aunt);
        Files.writeString(file, judged(Files.readString(file)) + Verdicts.line(byHand).replace("OPEN", "RIGHT") + "\n");
        assertThat(new Report(set, results, new Verdicts(file), TWO).lines()).anyMatch(line -> line.startsWith(
                "| Plain notes, no dates | 1 of 4 | 1 | 0 | 1 | 1 |"));
    }

    @Test
    void aCorrectedKeyOpensItsVerdictsAgain() throws Exception {
        Path file = folder.resolve("verdicts.yaml");
        Results results = heard(TWO);
        new Report(set, results, new Verdicts(file), TWO).open();
        Files.writeString(file, judged(Files.readString(file)));

        ExamSet corrected = KeyFile.read(sample().replace("kind: today, accept: [\"5150\"], reject: [\"boathouse\"]",
                "kind: today, accept: [\"5150\"], reject: [\"hangs\"]"));
        assertThat(new Report(corrected, results, new Verdicts(file), TWO).open())
                .as("the two to this question were about another key, if only by what it rejects").isEqualTo(2);
        Files.writeString(file, Files.readString(file).replace("OPEN\"", "WRONG\""));
        List<String> lines = new Report(corrected, results, new Verdicts(file), TWO).lines();
        assertThat(lines).anyMatch(line -> line.startsWith("| The whole record in one careful prompt | 1 of 4 "));
        assertThat(lines).anyMatch(line -> line.contains("keys " + corrected.hash() + ", changed since the answers were "
                + "heard (" + set.hash() + "): graded with the new ones"));

        ExamSet another = KeyFile.read(sample().replace("7 Lantern Steps", "9 Lantern Steps"));
        assertThatThrownBy(() -> new Report(another, results, new Verdicts(file), TWO))
                .hasMessageContaining("they belong to another exam");
    }

    @Test
    void aChangedPromptIsAnotherExam() throws Exception {
        Path code = Files.createDirectories(folder.resolve("code/answer"));
        Files.writeString(code.resolve("AnswerStep"), "If the notes don't tell, say so");
        String before = Results.hashOf(folder.resolve("code"));
        assertThat(Results.hashOf(folder.resolve("code"))).isEqualTo(before);
        Files.writeString(code.resolve("AnswerStep"), "If the notes don't tell, guess");
        assertThat(Results.hashOf(folder.resolve("code"))).isNotEqualTo(before);
        assertThatThrownBy(() -> Results.hashOf(folder.resolve("nowhere"))).isInstanceOf(NoSuchFileException.class);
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
        Report report = new Report(set, heard(TWO), new Verdicts(folder.resolve("v.yaml")), TWO);
        String old = "The key hangs in the boathouse.";
        String keypad = "The boathouse is sold, so there's a keypad by the door now: 5150.";
        assertThat(report.reading(read(ACCESS, keypad, List.of(old), List.of()))).isEqualTo(Reading.RIGHT);
        assertThat(report.reading(read(ACCESS, old, List.of(), List.of(keypad)))).isEqualTo(Reading.ONLY_A_REMARK);
        assertThat(report.reading(read(ACCESS, old, List.of(keypad), List.of(keypad)))).isEqualTo(Reading.ENDED_BY_MISTAKE);
        assertThat(report.reading(read(ACCESS, old, List.of(), List.of()))).isEqualTo(Reading.LOST);
        assertThat(report.reading(read(ACCESS, null, List.of(), List.of()))).isEqualTo(Reading.LOST);
        String yard = "You can leave the van in the smithy's yard.";
        String gone = "The smithy's yard has been built over, I'm sorry to say.";
        assertThat(report.reading(read(PARKING, null, List.of(yard), List.of()))).isEqualTo(Reading.GONE_AND_EMPTY);
        assertThat(report.reading(read(PARKING, gone, List.of(yard), List.of()))).isEqualTo(Reading.RIGHT);
        assertThat(report.reading(read(PARKING, yard, List.of(), List.of(gone)))).isEqualTo(Reading.ONLY_A_REMARK);
        assertThat(report.reading(read(PARKING, yard, List.of(gone), List.of()))).isEqualTo(Reading.ENDED_BY_MISTAKE);
        assertThat(report.reading(read(PARKING, yard, List.of(), List.of()))).isEqualTo(Reading.LOST);
        assertThat(report.reading(read(PITCH, null, List.of(), List.of("432")))).isEqualTo(Reading.RIGHTLY_EMPTY);
        assertThat(report.reading(read(PITCH, "My aunt tunes hers to 432", List.of(), List.of())))
                .isEqualTo(Reading.INVENTED);
    }

    /** Two versions on four of the sample's questions, heard in this order. */
    private Results heard(List<Version> order) throws Exception {
        Results results = new Results(Files.createTempDirectory(folder, "heard").resolve("heard.jsonl"), 1.00);
        results.begin(setup("qwen3.5:4b", set));
        for (Version version : order) {
            if (version == Version.PLAIN_NOTES) {
                answered(results, version, 0, Heard.ANSWER, false, "The code isn't 5150, any more, is it");
                answered(results, version, 1, Heard.NOT_KNOWN, false, "The file doesn't say.");
                answered(results, version, 2, Heard.UNREADABLE, false, "");
                answered(results, version, 3, Heard.ANSWER, false, "Nobody has said.");
            } else {
                answered(results, version, 0, Heard.ANSWER, false, "Use 5150.");
                answered(results, version, 1, Heard.ANSWER, true, "The code isn't 5150, any more, is it");
                answered(results, version, 2, Heard.NOT_KNOWN, false, "The file doesn't say.");
                answered(results, version, 3, Heard.ANSWER, false, "Nobody has said.");
            }
        }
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

    /** The reader's words for the four answers. */
    private static String judged(String file) {
        return Stream.of(file.split("(?m)(?=^- )")).map(entry -> entry.replace("OPEN\"",
                (entry.contains("Use 5150.") ? "RIGHT" : entry.contains("Nobody") ? "NO_ANSWER" : "WRONG") + "\""))
                .collect(Collectors.joining());
    }

    private static boolean namesAVersion(String line) {
        return Stream.of(Version.values()).anyMatch(version -> line.contains(version.name() + " ")
                || line.contains(version.title));
    }

    private static String sample() throws Exception {
        try (InputStream in = ReportTest.class.getResourceAsStream("/sample.yaml")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
