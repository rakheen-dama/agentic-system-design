package com.agenticsystemdesign.codeexecution.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.analyst.Attempt;
import com.agenticsystemdesign.codeexecution.analyst.Language;
import com.agenticsystemdesign.codeexecution.exam.Exam.Outcome;
import com.agenticsystemdesign.codeexecution.exam.Exam.Result;
import com.agenticsystemdesign.codeexecution.exam.Exam.Version;
import com.agenticsystemdesign.codeexecution.exam.ReadersSheet.Entry;
import com.agenticsystemdesign.codeexecution.gateway.ModelException;
import com.agenticsystemdesign.codeexecution.gateway.ModelException.Kind;
import com.agenticsystemdesign.codeexecution.gateway.ModelGateway;
import com.agenticsystemdesign.codeexecution.gateway.ModelRequest;
import com.agenticsystemdesign.codeexecution.gateway.ModelResponse;
import com.agenticsystemdesign.codeexecution.gateway.Price;
import com.agenticsystemdesign.codeexecution.gateway.Retry;
import com.agenticsystemdesign.codeexecution.gateway.ScriptedModel;
import com.agenticsystemdesign.codeexecution.naive.ToolLoop;
import com.agenticsystemdesign.codeexecution.rival.Queries;
import com.agenticsystemdesign.codeexecution.rival.QueryTool;
import com.agenticsystemdesign.codeexecution.run.Runs;
import com.agenticsystemdesign.codeexecution.sandbox.Ending;
import com.agenticsystemdesign.codeexecution.tools.Door;
import com.agenticsystemdesign.codeexecution.tools.Reads;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The exam itself: what counts as an answer, what counts at all, and that a reader's grades land where they belong. */
class ExamTest {

    private static final QueryTool MARCH = new QueryTool(Shop.VAN, Shop.BOOK);
    private static final QueryTool SECOND = new QueryTool(ExamTable.SECOND_VAN, ExamTable.SECOND_BOOK);
    private static final ModelException AWAY = new ModelException(Kind.RETRYABLE, "no answer from Ollama", null);
    private static final String LATE = "How many boxes came late on Thursday 11 March?";
    private static final String TWO_HOURS = "Which boxes came more than two hours late?";
    private static final String COMPLAINED = "Which customers complained about a late box?";
    private static final String YAML = """
            - {id: T1, kind: ONE_FILTER, question: "%s", march: ["15"], secondMarch: ["11"],
               sql: "SELECT COUNT(*) FROM deliveries WHERE late AND day = '2027-03-11'"}
            - {id: T5, kind: NONE, question: "%s", march: [], secondMarch: ["5031 | 130"],
               sql: "SELECT id, minutes_late FROM deliveries WHERE minutes_late > 120"}
            - {id: T7, kind: NOT_THERE, question: "%s", missing: "complaints aren't recorded"}
            """.formatted(LATE, TWO_HOURS, COMPLAINED);

    private final ExamSet set = ExamSet.parse("tuning", YAML, MARCH, SECOND);
    private final ScriptedModel model = new ScriptedModel().respondWith(ExamTest::reply);
    private final ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 32_768,
            new Retry(1, Duration.ZERO, Duration.ZERO));
    private final Runs runs = new Runs(0.02, 8);
    @TempDir private Path folder;

    /** The query for T1 is right by luck: its 15 is written into it. */
    private static ModelResponse reply(ModelRequest request) {
        if (request.purpose().equals("ping")) {
            return ScriptedModel.reply("OK");
        }
        String text = request.messages().get(1).content();
        boolean isQuery = request.purpose().equals("query");
        if (request.purpose().equals("plain")) {
            return ScriptedModel.reply(text.contains(LATE) ? "Fourteen." : text.contains(TWO_HOURS) ? "None." : "Can't tell: no.");
        }
        return ScriptedModel.reply(text.contains(COMPLAINED) ? "Can't tell: nobody wrote it down."
                : text.contains(LATE) ? isQuery ? "```sql\nSELECT 15\n```" : "```python\ncount\n```"
                : isQuery ? "```sql\nSELECT id FROM deliveries WHERE minutes_late > 120\n```" : "```python\nstops\n```");
    }

    /** Stands in for Python: the program "count" is right in both months, "stops" stops. */
    private static Language programs(String count) {
        return new Language() {
            @Override
            public String noun() {
                return "program";
            }

            @Override
            public String block() {
                return "python";
            }

            @Override
            public String prompt() {
                return "";
            }

            @Override
            public Attempt run(String code) {
                return switch (code) {
                    case "count" -> new Attempt(code, Ending.FINISHED, count, null, null, 0, Reads.NONE, List.of());
                    case "no docker" -> new Attempt(code, Ending.NO_SANDBOX, "", "no sandbox", "no docker", 0, Reads.NONE,
                            List.of());
                    default -> new Attempt(code, Ending.FAILED, "", "KeyError: ours", null, 1, Reads.NONE, List.of());
                };
            }
        };
    }

    @Test
    void anAnswerAStopAndACannotTellAreToldApart() throws Exception {
        Map<String, Outcome> outcomes = new HashMap<>();
        for (Result one : sit("one", 7)) {
            outcomes.put(one.id() + " " + one.version() + " " + one.month(), one.outcome());
        }
        assertThat(outcomes).isEqualTo(Map.ofEntries(Map.entry("T1 PLAIN 1", Outcome.ANSWER),
                Map.entry("T1 QUERY 1", Outcome.ANSWER), Map.entry("T1 PROGRAM 1", Outcome.ANSWER),
                Map.entry("T5 PLAIN 1", Outcome.ANSWER), Map.entry("T5 QUERY 1", Outcome.ANSWER),
                Map.entry("T5 PROGRAM 1", Outcome.NO_ANSWER), Map.entry("T7 PLAIN 1", Outcome.SAYS_IT_CANT),
                Map.entry("T7 QUERY 1", Outcome.SAYS_IT_CANT), Map.entry("T7 PROGRAM 1", Outcome.SAYS_IT_CANT),
                Map.entry("T1 QUERY 2", Outcome.ANSWER), Map.entry("T1 PROGRAM 2", Outcome.ANSWER),
                Map.entry("T5 QUERY 2", Outcome.ANSWER)));

        model.respondWith(request -> request.purpose().equals("plain") ? ScriptedModel.reply(" ")
                : ScriptedModel.reply(""));
        assertThat(sit("empty", 7)).hasSize(9).allMatch(one -> one.outcome() == Outcome.NO_ANSWER);
    }

    /** The reader sees no version, and code turns the numbers back into answers. */
    @Test
    void theTableCountsWhatTheReaderSaid() throws Exception {
        sit("graded", 7);
        try (Results results = Results.open(folder.resolve("graded.jsonl"), 1.00)) {
            ReadersSheet sheet = new ReadersSheet(set, results);
            Path file = folder.resolve("sheet.json");
            sheet.write(file);
            assertThat(Files.readString(file)).doesNotContain("PLAIN", "QUERY", "PROGRAM", "SELECT", "scripted");
            assertThat(sheet.entries()).hasSize(11).extracting(Entry::rightAnswer)
                    .containsOnly("15", "11", "None", "5031 | 130", "The data can't tell: complaints aren't recorded");

            Map<Integer, String> grades = new HashMap<>();
            for (Entry one : sheet.entries()) {
                boolean right = one.rightAnswer().startsWith("The data can't") || one.answer().contains(one.rightAnswer())
                        || one.answer().contains("5031");
                grades.put(one.number(), right ? "RIGHT" : "WRONG");
            }
            List<String> table = new ExamTable(set, results, sheet.grades(grades(grades))).lines();
            assertThat(table).contains("| Without the fix: rows into the context | 2 | 1 | 0 | 0 | - |",
                    "| The rival: one query | 3 | 0 | 0 | 0 | 1 of 2 |", "| The module: a program | 2 | 0 | 0 | 1 | 0 of 1 |")
                    .noneMatch(line -> line.contains("INCOMPLETE"));

            grades.remove(3);
            assertThatThrownBy(() -> sheet.grades(grades(grades))).hasMessageContaining("has no grade for number 3");
            grades.put(3, "RIGHT");
            grades.put(12, "RIGHT");
            assertThatThrownBy(() -> sheet.grades(grades(grades))).hasMessageContaining("[12]");
        }
    }

    private Path grades(Map<Integer, String> grades) throws IOException {
        StringBuilder json = new StringBuilder("{");
        grades.forEach((number, grade) -> json.append(json.length() > 1 ? ", " : "").append('"').append(number)
                .append("\": \"").append(grade).append('"'));
        return Files.writeString(folder.resolve("grades.json"), json + "}");
    }

    @Test
    void withoutAModelItFailsAndCountsNothing() throws Exception {
        model.respondWith(request -> {
            throw AWAY;
        });
        assertThatThrownBy(() -> sit("away", 7)).isInstanceOf(ModelException.class);
        assertThat(model.received()).as("four tries, and after each a look whether the model is there").hasSize(8);
        assertThat(saved("away")).isEmpty();

        model.respondWith(ExamTest::reply);
        assertThat(sit("away", 99)).as("it carries on").hasSize(12);
        int asked = model.received().size();
        assertThat(sit("away", 99)).hasSize(12);
        assertThat(model.received()).as("nothing is asked twice").hasSize(asked);
    }

    @Test
    void withoutDockerNothingIsSavedEither() throws Exception {
        model.respondWith(request -> ScriptedModel.reply("```python\nno docker\n```"));
        ExamSet programsOnly = ExamSet.parse("tuning", "- {id: T7, kind: NOT_THERE, question: x, missing: y, "
                + "versions: [PROGRAM]}", MARCH, SECOND);
        assertThatThrownBy(() -> sit("docker", 7, programsOnly)).isInstanceOf(Exam.NoSandbox.class);
        assertThat(saved("docker")).isEmpty();
    }

    /** The model is there, and Ollama can't make out what it writes for this one question, however often it is asked. */
    @Test
    void aQuestionThatFailsAgainAndAgainIsAnOutcomeAndTheExamGoesOn() throws Exception {
        model.respondWith(request -> {
            if (request.messages().toString().contains(LATE) && request.purpose().equals("plain")) {
                throw new ModelException(Kind.REJECTED, "Ollama returned 400", null);
            }
            return reply(request);
        });
        assertThat(sit("fails", 7)).hasSize(12).filteredOn(one -> one.text().equals("Ollama returned 400")).singleElement()
                .satisfies(one -> assertThat(one.outcome()).isEqualTo(Outcome.NO_ANSWER));
    }

    @Test
    void anotherModelKeyOrCodeDoesNotGoOnWithThisExamAndNothingIsSpentPastTheCap() throws Exception {
        sit("mixed", 7);
        try (Results results = Results.open(folder.resolve("mixed.jsonl"), 1.00)) {
            assertThatThrownBy(() -> results.begin(new Results.Setup("other", "s", "c", set.hash(), 7, LocalDate.EPOCH)))
                    .hasMessageContaining("Two exams don't mix");
            assertThatThrownBy(() -> Results.open(folder.resolve("mixed.jsonl"), 1.00)).hasMessageContaining("another exam");
        }
        Files.writeString(folder.resolve("mixed.jsonl"), "{\"result\": {\"id\": \"T1\"}}\n", StandardOpenOption.APPEND);
        assertThatThrownBy(() -> saved("mixed")).hasMessageContaining("can't be read");

        try (Results results = Results.open(folder.resolve("poor.jsonl"), 0.01)) {
            assertThatThrownBy(() -> exam(results).sit(set, setup(7))).hasMessageContaining("the exam may cost $0.01");
        }
    }

    @Test
    void aWrongKeyIsRefusedBeforeAnythingIsAsked() throws Exception {
        assertThat(ExamTable.set("tuning").questions()).hasSize(8);
        assertThat(ExamTable.set("filmed").questions()).hasSize(8);
        for (Map.Entry<String, String> wrong : Map.of("march: [\"15\"]", "march: [\"14\"]", "secondMarch: [\"11\"]",
                "secondMarch: []", "minutes_late > 120", "minutes_late > 60", "id: T5", "id: T1", "kind: NOT_THERE",
                "kind: NONE", "kind: NONE", "kind: WEEKS").entrySet()) {
            String yaml = YAML.replace(wrong.getKey(), wrong.getValue());
            assertThat(yaml).isNotEqualTo(YAML);
            assertThatThrownBy(() -> ExamSet.parse("tuning", yaml, MARCH, SECOND)).as(yaml)
                    .isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("mistakes in tuning");
        }
        assertThatThrownBy(() -> ExamSet.parse("held-out", YAML, MARCH, SECOND)).hasMessageContaining("1 of 6 questions");
    }

    @Test
    void theSavedRunShowsEveryAnswerToTheStepByStepQuestions() throws Exception {
        ExamSet steps = ExamSet.parse("filmed", YAML.replace("ONE_FILTER", "STEPS").replace("march: [\"15\"]",
                "versions: [QUERY, PROGRAM], march: [\"15\"]"), MARCH, SECOND);
        sit("steps", 7, steps);
        assertThat(ExamTable.stepByStep(steps, Results.read(folder.resolve("steps.jsonl")))).containsExactly(
                "A saved run: scripted, 1970-01-01", "", LATE, "The right answer: 15", "- the query, not checked:",
                "  | ?column?\n  | 15\n  | 1 row", "- the program, not checked:", "  | 15");
    }

    private List<Result> sit(String file, long seed) throws IOException {
        return sit(file, seed, set);
    }

    private List<Result> sit(String file, long seed, ExamSet set) throws IOException {
        try (Results results = Results.open(folder.resolve(file + ".jsonl"), 1.00)) {
            Exam exam = exam(results);
            exam.sit(set, new Results.Setup("scripted", "s", "c", set.hash(), seed, LocalDate.EPOCH));
            exam.repeat(new Queries(SECOND), programs("11"));
        }
        return saved(file);
    }

    private Exam exam(Results results) {
        return new Exam(gateway, new ToolLoop(gateway, Shop.TOOLS, Door::new), new Queries(MARCH), programs("15"), runs,
                results, Duration.ZERO);
    }

    private Results.Setup setup(long seed) {
        return new Results.Setup("scripted", "s", "c", set.hash(), seed, LocalDate.EPOCH);
    }

    private List<Result> saved(String file) throws IOException {
        return Results.read(folder.resolve(file + ".jsonl")).results();
    }
}
