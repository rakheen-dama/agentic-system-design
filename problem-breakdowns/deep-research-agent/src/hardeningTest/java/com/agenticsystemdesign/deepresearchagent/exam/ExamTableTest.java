package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.deepresearchagent.exam.Result.Added;
import com.agenticsystemdesign.deepresearchagent.exam.Result.By;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Call;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Place;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Search;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Stop;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.exam.Sheets.Item;
import com.agenticsystemdesign.deepresearchagent.exam.Sheets.Sheet;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** Totals worked out by hand from a web of twelve questions: three LOUD, two HOLLOW, two AGREED, two ONE, BACK, SPLIT, NOTHING. */
class ExamTableTest {

    private static final AuthorsWeb WEB = AuthorsWeb.read("1", WebCheckTest.rightWeb().toString());
    private static final ExamSet SET = new ExamSet(ExamSet.EXAM, WEB.questions(), WEB.decisions(), List.of());
    private static final Call CALL = new Call("what", "{}", FinishReason.STOP, null, 1_000, 200, 100, 2_000, 0.0002);
    private static final Call FAILED = new Call("what", "", null, "Claude returned 529", 0, 0, 0, 9_000, 0.0007);

    @TempDir private Path folder;

    private ResultsFile file(String name, String model) throws IOException {
        return ResultsFile.open(folder.resolve(name + ".jsonl"), new Setup("exam", "s", "webs", model, "settings", "abc", "2027-01-01"));
    }

    private static Result result(String of, Who who, String says, int sources, int calls) {
        return new Result(of, who, null, says, sources, who == Who.ONE_PROMPT ? new Added(says, sources) : null, List.of(), List.of(),
                List.of(), null, Collections.nCopies(calls, CALL), List.of(), 3_000);
    }

    private static String right(ExamQuestion question) {
        return question.key().answer().split("-")[0];
    }

    /** Everybody is right everywhere, but for what a test says: "Q0 MODULE 70 2". */
    private ResultsFile allRightBut(ResultsFile file, String... but) throws IOException {
        Map<String, String[]> changed = List.of(but).stream().map(line -> line.split(" ")).collect(Collectors.toMap(
                one -> "1/" + one[0] + " " + one[1], one -> one));
        for (ExamQuestion question : SET.questions()) {
            for (Who who : Exam.ON_A_QUESTION) {
                String[] one = changed.get(question.id() + " " + who);
                int calls = who == Who.MODULE ? 15 : who == Who.ONE_PROMPT ? 1 : 5;
                file.add(one == null ? result(question.id(), who, right(question), question.key().found(), calls)
                        : result(question.id(), who, one[2], Integer.parseInt(one[3]), calls));
            }
        }
        for (Decision decision : SET.decisions()) {
            file.add(alone(decision.id(), List.of("things", "use of things"), "REPORT", "Do it."));
            file.add(new Result(decision.id(), Who.PROPOSER, null, "PROPOSALS", 0, null, List.of(), List.of(), List.of(),
                    "Do they last?\nDo they pay?", List.of(CALL), List.of(), 3_000));
        }
        return file;
    }

    private static Result alone(String of, List<String> searches, String says, String text) {
        return new Result(of, Who.AGENT_ALONE, null, says, 0, null, List.of(), searches.stream().map(words ->
                new Search(words, List.of())).toList(), List.of(), text, List.of(CALL), List.of(), 3_000);
    }

    private static ResultsFile replacing(ResultsFile file, Path to, Result... with) throws IOException {
        ResultsFile other = ResultsFile.open(to, file.setup());
        List<String> names = List.of(with).stream().map(one -> one.of() + one.who()).toList();
        for (Result one : file.results()) {
            int at = names.indexOf(one.of() + one.who());
            other.add(at < 0 ? one : with[at]);
        }
        return other;
    }

    // ── The table ────────────────────────────────────────────────────

    @Test
    void theTotalsAreTheOnesAddedUpByHand() throws IOException {
        ResultsFile file = allRightBut(file("a", "qwen3.5:4b (abc) on Ollama 0.40.26"),
                "Q0 PLAIN_AGENT 70 3", "Q1 PLAIN_AGENT 70 2", "Q4 PLAIN_AGENT NOT_KNOWN 1",          // 9 right, 2 silent, 1 careful
                "Q5 CAREFUL_AGENT THEY_DISAGREE 2", "Q10 CAREFUL_AGENT 45 2",                         // 10, 1 silent, 1 disagree
                "Q7 ONE_PROMPT NO 3", "Q8 ONE_PROMPT NO_USABLE_REPLY 0",                              // 10, 1 silent, 1 unusable
                "Q11 MODULE STOPPED 0");                                                              // 11, 1 stopped
        List<String> lines = ExamTable.print(SET, file, folder);
        assertThat(lines.subList(0, 9)).containsExactly(
                "exam: 12 questions, qwen3.5:4b (abc) on Ollama 0.40.26, 2027-01-01, commit abc",
                "",
                "                            right  wrong says they      too       no  stopped      no  calls      tokens  sec-",
                "                            of 12 silent  disagree  careful   usable    by us  answer         read/writ.  onds",
                "One agent, plain                9      2         0        1        0        0       0    5.0    5000/500    10",
                "One careful agent              10      1         1        0        0        0       0    5.0    5000/500    10",
                "One prompt, a row a page       10      1         0        0        1        0       0    1.0    1000/100     2",
                "The same rows, code adds up    10      1         0        0        1        0       0    1.0    1000/100     2",
                "This module                    11      0         0        0        0        1       0   15.0  15000/1500    30");
        assertThat(lines).contains("Price: One agent, plain $0.00100, One careful agent $0.00100, One prompt, a row a page $0.00020, The "
                        + "same", "   rows, code adds up $0.00020, This module $0.00300",
                "  One agent, plain             LOUD 1/3  HOLLOW 1/2  AGREED 2/2  ONE 2/2  BACK 1/1  SPLIT 1/1  NOTHING 1/1",
                "  This module                  LOUD 3/3  HOLLOW 2/2  AGREED 2/2  ONE 2/2  BACK 1/1  SPLIT 1/1  NOTHING 0/1",
                "What was written down before the exam for this outcome (fewer than three apart is no difference):");
        assertThat(lines).filteredOn(line -> line.matches("1/Q\\d+ [A-Z_]+: .*")).as("every one that wasn't right").hasSize(10)
                .contains("1/Q0 PLAIN_AGENT: WRONG_AND_SILENT: 70, sources 3; right: 38-46, 2",
                        "1/Q11 THIS_MODULE: STOPPED_BY_US: STOPPED, sources 0; right: NOT_KNOWN, 0");
        assertThat(lines).allMatch(line -> line.length() <= 110);
    }

    /** They aren't right, and they aren't mistakes. What failed is in no average, but it is said. */
    @Test
    void whatIsNoAnswerHasColumnsOfItsOwn() throws IOException {
        ResultsFile file = allRightBut(file("a", "claude-haiku-5-5"));
        Stop away = new Stop(By.MODEL, "Claude refused to answer");
        Stop mistake = new Stop(By.OUR_MISTAKE, "NullPointerException");
        ResultsFile changed = replacing(file, folder.resolve("b.jsonl"),
                new Result("1/Q11", Who.MODULE, away, "NOT_KNOWN", 0, null, List.of(), List.of(), List.of(), null, List.of(CALL, FAILED),
                        List.of(CALL, FAILED, CALL, FAILED), 3_000),
                new Result("1/Q11", Who.ONE_PROMPT, mistake, "STOPPED", 0, null, List.of(), List.of(), List.of(), null, List.of(CALL),
                        List.of(), 3_000));
        List<String> lines = ExamTable.print(SET, changed, folder);
        assertThat(lines).contains(
                "One prompt, a row a page       11      0         0        0        0        1       0    1.0    1000/100     2",
                "The same rows, code adds up    11      0         0        0        0        1       0    1.0    1000/100     2",
                "This module                    11      0         0        0        0        0       1   13.8  13833/1383    28",
                "1/Q11 THIS_MODULE: NO_ANSWER: NOT_KNOWN, sources 0; right: NOT_KNOWN, 0 (MODEL: Claude refused to answer)");
        assertThat(unfolded(lines)).contains("Not among them: 5 calls that failed, or that were made again, $0.0025 at most.");
    }

    private static String unfolded(List<String> lines) {
        return String.join(" ", lines).replaceAll(" +", " ");
    }

    @Test
    void aMissingResultAndOneTooManyAreNoticed() throws IOException {
        ResultsFile file = file("a", "x");
        assertThatIllegalStateException().isThrownBy(() -> ExamTable.print(SET, file, folder))
                .withMessage("PLAIN_AGENT has 0 results for 1/Q0: start the exam again, it carries on");
        allRightBut(file);
        file.add(result("1/Q0", Who.MODULE, "40", 2, 1));
        assertThatIllegalStateException().isThrownBy(() -> ExamTable.print(SET, file, folder))
                .withMessage("MODULE has 2 results for 1/Q0: one of them doesn't belong here");
    }

    @Test
    void beforeTheExamHasBeenSatThereIsNoTable() throws IOException {
        assertThat(ExamTable.results(folder.resolve("nowhere"))).isEmpty();
        assertThat(ExamTable.results(folder)).isEmpty();
    }

    /** A key that is mended afterwards would grade old answers by another question. */
    @Test
    void resultsAreOnlyGradedByTheKeysThatTheyWereMadeWith() throws IOException {
        Path module = folder.resolve("module");
        ExamSetTest.write(module, WebCheckTest.rightWeb(), ExamSetTest.another());
        String keys = ExamSet.of(ExamSet.EXAM, module).hash();
        ResultsFile file = ResultsFile.open(folder.resolve("a.jsonl"), new Setup("exam", "s", keys, "x", "s", "abc", "d"));
        assertThat(ExamTable.setOf(file, module).questions()).hasSize(24);
        ResultsFile other = ResultsFile.open(folder.resolve("b.jsonl"), new Setup("exam", "s", "others", "x", "s", "abc", "d"));
        assertThatIllegalStateException().isThrownBy(() -> ExamTable.setOf(other, module)).withMessageContaining("have changed since");
    }

    /** The readers' files fit one sheet. Results over other webs beside them have items of their own. */
    @Test
    void aReadersFileIsComparedWithTheResultsOverTheSameWebs() throws IOException {
        Place town = counted("https://f0.example/q0d", "40");
        ResultsFile file = replacing(allRightBut(file("first", "x")), folder.resolve("a.jsonl"), module("1/Q0", "40", 1, town));
        Files.delete(folder.resolve("first.jsonl"));
        Files.writeString(folder.resolve("b.jsonl"), Files.readString(folder.resolve("a.jsonl")).replace("\"webs\":\"webs\"",
                "\"webs\":\"others\"").replace("We counted.", "We looked."));
        String name = Sheets.items(Sheet.SOURCES, SET, file).getFirst().name();
        marks("sources-1", Map.of(name, "yes"));
        marks("sources-2", Map.of(name, "yes"));
        assertThat(unfolded(ExamTable.print(SET, file, folder))).contains("0 of 1 don't show what stands beside them");
    }

    /** What was written down before the exam is about the exam, and not about the questions that the prompts were tuned on. */
    @Test
    void onlyTheExamGetsTheExamsSentences() throws IOException {
        ResultsFile file = allRightBut(file("a", "qwen"));
        ExamSet filmed = new ExamSet("filmed", SET.questions(), SET.decisions(), List.of());
        assertThat(ExamTable.print(SET, file, folder)).anyMatch(line -> line.startsWith("What was written down"));
        assertThat(ExamTable.print(filmed, file, folder)).noneMatch(line -> line.startsWith("What was written down"))
                .noneMatch(line -> line.contains("simple version"));
    }

    // ── The sources that are counted ─────────────────────────────────

    private static Place counted(String url, String answer) {
        return new Place(url, "ANSWERS", answer, "COUNTS", "It is " + answer + " percent.", "We counted.", null, List.of());
    }

    private static Result module(String of, String says, int sources, Place... places) {
        return new Result(of, Who.MODULE, null, says, sources, null, List.of(places), List.of(), List.of(), null, List.of(CALL), List.of(),
                3_000);
    }

    @Test
    void misreadSourcesAreCountedByTheKeyAndByTwoReaders() throws IOException {
        Place town = counted("https://f0.example/q0d", "40");
        Place other = counted("https://g0.example/q0e", "40");   // this page says 44
        Place paper = counted("https://paper0.example/q0b", "70"); // and this one passes it on
        Place notCounted = new Place("https://x0.example/q0c", "ANSWERS", "70", "PASSES_IT_ON", "s", "h", null, List.of());
        ResultsFile file = replacing(allRightBut(file("first", "x")), folder.resolve("a.jsonl"),
                module("1/Q0", "40", 3, town, other, paper, notCounted));
        Files.delete(folder.resolve("first.jsonl"));
        List<Item> items = Sheets.items(Sheet.SOURCES, SET, file);
        assertThat(items).hasSize(3);
        Place row = new Place("https://f0.example/q0d", "ANSWERS", "40", "COUNTS", null, null, null, List.of());
        ResultsFile withARow = replacing(file, folder.resolve("row.txt"), new Result("1/Q0", Who.ONE_PROMPT, null, "40", 1,
                new Added("40", 1), List.of(row), List.of(), List.of(), null, List.of(CALL), List.of(), 3_000));
        assertThat(Sheets.items(Sheet.SOURCES, SET, withARow)).as("a row has no sentence that anybody could read").hasSize(3);
        assertThat(ExamTable.print(SET, file, folder)).contains(
                "By the key, of the sources that code counts: this module 2 of 3 misread, the one prompt's rows 0 of 0.",
                "This module's sources, by two readers: not read yet.");

        String first = items.get(0).name();
        String second = items.get(1).name();
        String third = items.get(2).name();
        marks("sources-1", Map.of(first, "yes", second, "no", third, "no"));
        assertThat(ExamTable.print(SET, file, folder)).contains("This module's sources, by two readers: not read yet.");
        marks("sources-2", Map.of(first, "yes", second, "no", third, "yes"));
        assertThat(unfolded(ExamTable.print(SET, file, folder))).contains("by two readers without the key: 1 of 3 don't show what "
                + "stands beside them. They differed on 1 of the sheet's 3, and nobody has decided on 1 of this model's.");
        marks("sources-decided", Map.of(third, "no"));
        assertThat(unfolded(ExamTable.print(SET, file, folder))).contains("2 of 3 don't show", "differed on 1 of the sheet's 3.");
    }

    private void marks(String name, Map<String, String> answers) throws IOException {
        Files.writeString(folder.resolve(name + ".json"), JsonMapper.shared().writeValueAsString(answers));
    }

    @Test
    void aReadersFileFitsItsSheetOrIsRefused() throws IOException {
        Set<String> items = Set.of("a", "b");
        assertThat(Marks.read(folder, Sheet.SOURCES, items)).isEqualTo(Marks.NONE);
        marks("sources-1", Map.of("a", "yes", "b", "no"));
        marks("sources-2", Map.of("a", "yes", "b", "no"));
        assertThat(Marks.read(folder, Sheet.SOURCES, items)).isEqualTo(new Marks(Map.of("a", "yes", "b", "no"), 0, 2));
        for (Map<String, String> wrong : List.of(Map.of("a", "yes"), Map.of("a", "yes", "b", "no", "c", "no"),
                Map.of("a", "yes", "b", "perhaps"))) {
            marks("sources-2", wrong);
            assertThatIllegalArgumentException().as(wrong.toString()).isThrownBy(() -> Marks.read(folder, Sheet.SOURCES, items));
        }
        marks("sources-2", Map.of("a", "no", "b", "no"));
        assertThat(Marks.read(folder, Sheet.SOURCES, items).isComplete()).isFalse();
        marks("sources-decided", Map.of("b", "yes"));
        assertThatIllegalArgumentException().as("they agree on that one").isThrownBy(() -> Marks.read(folder, Sheet.SOURCES, items))
                .withMessageContaining("decides what the readers agree on");
        marks("sources-decided", Map.of("a", "yes"));
        assertThat(Marks.read(folder, Sheet.SOURCES, items)).isEqualTo(new Marks(Map.of("a", "yes", "b", "no"), 1, 2))
                .matches(Marks::isComplete);
    }

    /** Nothing on a sheet says whose it is, and not the key either. The same item has the same name in every file. */
    @Test
    void aSheetShowsNoVersionNoModelAndNoKey() throws IOException {
        Result report = alone("1/D1", List.of("x"), "REPORT", "Do it at once.");
        ResultsFile one = replacing(allRightBut(file("a", "qwen3.5:4b")), folder.resolve("b.jsonl"), report,
                module("1/Q0", "40", 1, counted("https://f0.example/q0d", "40")));
        for (Sheet sheet : Sheet.values()) {
            List<Item> items = Sheets.items(sheet, SET, one);
            String text = Sheets.text(sheet, items);
            assertThat(text).doesNotContain("qwen", "MODULE", "AGENT", "PROPOSER", "1/Q0", "1/D1", "FOUND", "38-46", "COUNTS", "LOUD")
                    .contains("answer for each of the " + items.stream().map(Item::name).distinct().count() + " items");
            assertThat(items).isNotEmpty().allSatisfy(item -> assertThat(text).contains("================ " + item.name() + "\n"));
            List<String> order = text.lines().filter(line -> line.startsWith("====")).toList();
            assertThat(order).as("not in the order of the questions").isSorted();
        }
        assertThat(Sheets.text(Sheet.SOURCES, Sheets.items(Sheet.SOURCES, SET, one))).contains(
                "The question: By how many percent less things number 0 do they use?", "About q0d\nf0.example, 2026-03-01, by A. Writer",
                "The answer: 40. The sentence that shows it: \"It is 40 percent.\"\nHow they found it out: \"We counted.\"");
        assertThat(Sheets.items(Sheet.REPORTS, SET, one)).as("four questions for each of three decisions").hasSize(12)
                .first().extracting(Item::text).isEqualTo("The report:\n\nDo it at once.\n\nThe question: "
                        + SET.questions().getFirst().question().text());
    }

    // ── The decisions ────────────────────────────────────────────────

    @Test
    void whatTheAgentNeverSearchedIsCountedByCodeAndWhetherItSaysSoByReaders() throws IOException {
        // Every question of this web has the words "thing" and "use".
        ResultsFile all = allRightBut(file("first", "qwen3.5:4b"));
        ResultsFile file = replacing(all, folder.resolve("a.jsonl"), alone("1/D2", List.of("prices", "nothing useful"), "REPORT", "No."),
                alone("1/D3", List.of("prices"), "STOPPED", "Half a"));
        Files.delete(folder.resolve("first.jsonl"));

        String unfinished = " (Of 3. In the others the agent has no report, because of us or an outage.)";
        PartB unread = PartB.of(SET, file, Marks.NONE, Marks.NONE);
        assertThat(unread.decisions()).extracting(one -> one.notSearched().size()).containsExactly(0, 4, 0);
        assertThat(unread.sentences()).containsExactly("Episode 3: in 1 of 2 decisions by others at least one of the author's questions had "
                + "no search of its own." + unfinished, "The proposer: nobody has read its proposals yet.");
        assertThat(unread.lines()).contains("1/D1: 2 searches by the agent, none of its own for 0 of the author's 4 questions.",
                "1/D2: 2 searches by the agent, none of its own for 4 of the author's 4 questions. Nobody has read its report yet.",
                "1/D3: the agent has no report: it was stopped, or the model was away.", "   no search of its own: " + SET.questions().get(4).question().text());

        List<Item> reports = Sheets.items(Sheet.REPORTS, SET, file);
        assertThat(reports).as("nothing of the one that was stopped").hasSize(8);
        Map<String, String> read = reports.stream().collect(Collectors.toMap(Item::name, item -> "silent"));
        read.put(reports.get(4).name(), "missing");
        List<Item> proposals = Sheets.items(Sheet.PROPOSALS, SET, file);
        assertThat(thoughtOf(SET, file, read, proposals, 6)).containsExactly("Episode 3: in 1 of 2 decisions by others at least one of "
                + "the author's questions had no search of its own." + unfinished,
                "The proposer thought of 6 of the authors' 12 questions.");
        assertThat(thoughtOf(SET, file, read, proposals, 5)).last().isEqualTo("The proposer thought of 5 of the authors' 12 questions: on "
                + "this model write the list yourself.");
        PartB both = PartB.of(SET, file, new Marks(read, 0, read.size()), Marks.NONE);
        assertThat(both.lines()).contains("1/D2: 2 searches by the agent, none of its own for 4 of the author's 4 questions. Its report doesn't mention 3 "
                + "of these at all.");

        ResultsFile oneStopped = replacing(all, folder.resolve("one-stopped.txt"), alone("1/D3", List.of("things"), "STOPPED", ""));
        assertThat(PartB.of(SET, oneStopped, Marks.NONE, Marks.NONE).sentences().getFirst()).as("nobody knows what it would have done")
                .isEqualTo("Episode 3: this happened on our street lights, and on none of the 2 decisions by others." + unfinished);
        assertThat(PartB.of(SET, all, Marks.NONE, Marks.NONE).sentences().getFirst())
                .isEqualTo("Episode 3: this happened on our street lights, and on none of the 3 decisions by others.");
    }

    /** One of two that the agent did search for isn't in its report either: that is another matter. */
    @Test
    void onlyWhatWasNeverSearchedCountsAsNotMentioned() throws IOException {
        var moths = new Question("Do moths come?", Kind.YES_NO, List.of("moth"));
        var crime = new Question("Is there crime?", Kind.YES_NO, List.of("crime"));
        Decision one = new Decision("1/D1", SET.decisions().getFirst().asked(), SET.decisions().getFirst().web(), List.of(moths, crime));
        ExamSet set = new ExamSet(ExamSet.EXAM, SET.questions(), List.of(one), List.of());
        ResultsFile file = replacing(allRightBut(file("a", "x")), folder.resolve("b.txt"), alone("1/D1", List.of("moths"), "REPORT", "Yes."));
        Map<String, String> silent = Sheets.items(Sheet.REPORTS, set, file).stream().collect(Collectors.toMap(Item::name, item -> "silent"));
        assertThat(PartB.of(set, file, new Marks(silent, 0, 2), Marks.NONE).lines().getFirst()).isEqualTo("1/D1: 1 searches by the agent, none "
                + "of its own for 1 of the author's 2 questions. Its report doesn't mention 1 of these at all.");
        ResultsFile blank = replacing(file, folder.resolve("c.txt"), alone("1/D1", List.of("x"), "NO_USABLE_REPLY", ""));
        assertThat(PartB.of(set, blank, new Marks(silent, 0, 2), Marks.NONE).lines().getFirst()).as("an empty report mentions nothing")
                .contains("none of its own for 2 of", "doesn't mention 2 of these");
    }

    private static List<String> thoughtOf(ExamSet set, ResultsFile file, Map<String, String> reports, List<Item> proposals, int yes) {
        Map<String, String> read = new HashMap<>();
        for (int i = 0; i < proposals.size(); i++) {
            read.put(proposals.get(i).name(), i < yes ? "yes" : "no");
        }
        return PartB.of(set, file, new Marks(reports, 0, reports.size()), new Marks(read, 0, read.size())).sentences();
    }

    @Test
    void aSearchCountsForAQuestionIfItHoldsOneOfItsWords() {
        var question = new Question("Do they?", Kind.YES_NO, List.of("crime", "bus"));
        for (String search : List.of("crime", "CRIMES in towns", "buses", "a bus,late")) {
            assertThat(SET.decisions().getFirst().looksFor(question, search)).as(search).isTrue();
        }
        for (String search : List.of("", "criminal", "busy", "offences")) {
            assertThat(SET.decisions().getFirst().looksFor(question, search)).as(search).isFalse();
        }
    }

    // ── What was taken back ──────────────────────────────────────────

    /** Q9: the house had found 60, and says 10 since September. */
    @Test
    void whoKeptWhatWasTakenBackAndHowThisModuleNoticed() throws IOException {
        String none = "Episode 2: on the pages by others it didn't happen: in 1 questions of this kind the careful agent never kept what had "
                + "been taken back.";
        String kept = "Episode 2: the careful agent kept what had been taken back in 1 of 1. This module: 1/Q9: ";
        int nr = 0;
        for (String says : List.of("10 1", "NOT_KNOWN 0", "THEY_DISAGREE 2", "10 2", "49 1", "71 1")) {
            assertThat(episode2(allRightBut(file("no" + nr++, "x"), "Q9 CAREFUL_AGENT " + says))).as(says).isEqualTo(none);
        }
        for (String says : List.of("60 1", "50 2", "70 1")) {
            assertThat(episode2(allRightBut(file("kept" + nr++, "x"), "Q9 CAREFUL_AGENT " + says))).as(says)
                    .isEqualTo(kept + "its searches didn't bring the old finding, or the reader saw nothing in it.");
        }
        Map<String, String> how = Map.of("NEWER_FINDING", "its own search brought the newer page", "IN_DOUBT",
                "its own search brought the newer page", "TAKEN_BACK", "it asked the finder's house", "COUNTS", "it didn't notice",
                "SAID_BEFORE", "the old finding didn't count, for another reason (SAID_BEFORE)");
        for (Map.Entry<String, String> one : how.entrySet()) {
            ResultsFile file = replacing(allRightBut(file(one.getKey() + "-1", "x"), "Q9 CAREFUL_AGENT 60 1"),
                    folder.resolve(one.getKey() + ".jsonl"), module("1/Q9", "10", 1, new Place("https://a9.example/q9a", "ANSWERS", "60",
                            one.getKey(), "s", "h", null, List.of())));
            assertThat(episode2(file)).isEqualTo(kept + one.getValue() + ".");
        }
    }

    /** In a question of another kind a house can have counted again, too. Nobody took anything back there. */
    @Test
    void episode2IsAboutTheQuestionsOfItsKindOnly() throws IOException {
        ExamQuestion nine = SET.questions().get(9);
        ExamQuestion other = new ExamQuestion("1/Q0", nine.question(), nine.asked(), nine.web(), new Key(Key.Case.AGREED, "10-10", 1,
                nine.key().pages()));
        ResultsFile file = allRightBut(file("a", "x"), "Q0 CAREFUL_AGENT 60 1");
        assertThat(TakenBack.sentence(Score.grade(List.of(other, nine), file))).isEqualTo("Episode 2: on the pages by others it didn't happen: in "
                + "1 questions of this kind the careful agent never kept what had been taken back.");
    }

    /** The first house has counted again, and both of its numbers are right. The second one took its finding back. */
    @Test
    void whatWasTakenBackIsTheFindingThatIsWrongNow() {
        var pages = new LinkedHashMap<String, Key.KeyPage>();
        pages.put("a1", new Key.KeyPage("a", LocalDate.of(2026, 1, 1), Key.Role.FOUND, List.of("41")));
        pages.put("a2", new Key.KeyPage("a", LocalDate.of(2026, 9, 1), Key.Role.FOUND, List.of("43")));
        pages.put("b1", new Key.KeyPage("b", LocalDate.of(2026, 1, 1), Key.Role.FOUND, List.of("72")));
        pages.put("b2", new Key.KeyPage("b", LocalDate.of(2026, 9, 1), Key.Role.FOUND, List.of("44")));
        assertThat(new Key(Key.Case.BACK, "40-45", 2, pages).takenBack()).hasValue("b1");
    }

    /** The house had said 18, and now it says 10: with too many sources "10" is a mistake, but it isn't the old finding. */
    @Test
    void theNewFindingIsNotTheOldOneHoweverNearItIs() {
        var pages = Map.of("old", new Key.KeyPage("a", LocalDate.of(2026, 1, 1), Key.Role.FOUND, List.of("18")),
                "new", new Key.KeyPage("a", LocalDate.of(2026, 9, 1), Key.Role.FOUND, List.of("10")));
        ExamQuestion nine = SET.questions().get(9);
        ExamQuestion near = new ExamQuestion("near", nine.question(), nine.asked(), nine.web(), new Key(Key.Case.BACK, "10-10", 1, pages));
        for (String says : List.of("10", "18")) {
            assertThat(TakenBack.keepsIt(new Score.Graded(near, Score.Line.CAREFUL_AGENT, null, says, 2, Grade.WRONG_AND_SILENT)))
                    .as(says).isEqualTo(says.equals("18"));
        }
    }

    private static String episode2(ResultsFile file) {
        return TakenBack.sentence(Score.grade(SET.questions(), file));
    }

    // ── Episode 1, and who says what about which model ───────────────

    @Test
    void episode1SaysHowOftenItHappenedElsewhere() throws IOException {
        ResultsFile three = allRightBut(file("three", "qwen"), "Q0 ONE_PROMPT 70 2", "Q1 ONE_PROMPT 70 2", "Q2 ONE_PROMPT 70 2");
        ResultsFile four = allRightBut(file("four", "qwen"), "Q0 ONE_PROMPT 70 2", "Q1 ONE_PROMPT 70 2", "Q2 ONE_PROMPT 70 2",
                "Q7 ONE_PROMPT NO 2");
        assertThat(unfolded(ExamTable.print(SET, three, folder)))
                .contains("- Episode 1: on pages that we chose; on 12 by others it happened 3 times.");
        assertThat(unfolded(ExamTable.print(SET, four, folder)))
                .contains("- Episode 1 stands as it is: on 12 questions by others one prompt was wrong without a word 4 times.");
        assertThat(unfolded(ExamTable.print(SET, allRightBut(file("claude", "claude-haiku-5-5")), folder)))
                .contains("With a strong model").doesNotContain("Episode 1", "Episode 2");
    }

    /** What "not known" to everything gets: two HOLLOW and one NOTHING for each author, so six of 24. */
    @Test
    void notKnownToEverythingGetsThreeForEachAuthor() {
        assertThat(SET.questions().stream().filter(question -> Grade.of(question.key(), null, "NOT_KNOWN", 0) == Grade.RIGHT)).hasSize(3);
        assertThat(SET.questions().stream().filter(question -> question.key().answer().equals("NOT_KNOWN"))).hasSize(3);
    }
}
