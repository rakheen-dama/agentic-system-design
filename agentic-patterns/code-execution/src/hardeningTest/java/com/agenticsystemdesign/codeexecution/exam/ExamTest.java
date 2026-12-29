package com.agenticsystemdesign.codeexecution.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.offset;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.analyst.Attempt;
import com.agenticsystemdesign.codeexecution.analyst.Language;
import com.agenticsystemdesign.codeexecution.exam.Exam.Cost;
import com.agenticsystemdesign.codeexecution.exam.Exam.NoResult;
import com.agenticsystemdesign.codeexecution.exam.Exam.Outcome;
import com.agenticsystemdesign.codeexecution.exam.Exam.Result;
import com.agenticsystemdesign.codeexecution.exam.Exam.Version;
import com.agenticsystemdesign.codeexecution.exam.ReadersSheet.Entry;
import com.agenticsystemdesign.codeexecution.exam.ReadersSheet.Grade;
import com.agenticsystemdesign.codeexecution.gateway.ModelException;
import com.agenticsystemdesign.codeexecution.gateway.ModelException.Kind;
import com.agenticsystemdesign.codeexecution.gateway.ModelGateway;
import com.agenticsystemdesign.codeexecution.gateway.ModelRequest;
import com.agenticsystemdesign.codeexecution.gateway.ModelResponse;
import com.agenticsystemdesign.codeexecution.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.codeexecution.gateway.ModelResponse.Usage;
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
import java.time.Duration;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The exam itself: what is a version's result, and what says nothing about it. A scripted model sits it. */
class ExamTest {

    private static final QueryTool MARCH = new QueryTool(Shop.VAN, Shop.BOOK);
    private static final QueryTool SECOND = new QueryTool(ExamTable.SECOND_VAN, ExamTable.SECOND_BOOK);
    private static final String LATE = "How many boxes came late on Thursday 11 March?";
    private static final String TWO_HOURS = "Which boxes came more than two hours late?";
    private static final String COMPLAINED = "Which customers complained about a late box?";
    private static final String WHOLE_MONTH = "{\"first_day\": \"2027-03-01\", \"last_day\": \"2027-03-31\"}";

    private final ExamSet set = ExamSet.parse("tuning", """
            - {id: T1, kind: ONE_FILTER, question: "%s", march: ["15"], secondMarch: ["11"],
               sql: "SELECT COUNT(*) FROM deliveries WHERE late AND day = '2027-03-11'"}
            - {id: T5, kind: NONE, question: "%s", march: [], secondMarch: ["5031 | 130"],
               sql: "SELECT id, minutes_late FROM deliveries WHERE minutes_late > 120"}
            - {id: T7, kind: NOT_THERE, question: "%s", missing: "complaints aren't recorded"}
            """.formatted(LATE, TWO_HOURS, COMPLAINED), MARCH, SECOND);
    private final ScriptedModel model = new ScriptedModel().respondWith(ExamTest::reply);
    private Retry retry = new Retry(1, Duration.ZERO, Duration.ZERO);
    private int window = 32_768;
    private Runs runs = new Runs(0.02, 8);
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

    /** Stands in for Python: the program "count" is right in both months and takes 60 ms, "stops" stops. */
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
                if (code.equals("count") && !count.equals("no docker")) {
                    sleep(60);
                    return new Attempt(code, Ending.FINISHED, count, null, null, 0, Reads.NONE, List.of());
                }
                return code.equals("stops")
                        ? new Attempt(code, Ending.FAILED, "", "KeyError: ours", null, 1, Reads.NONE, List.of())
                        : new Attempt(code, Ending.NO_SANDBOX, "", "no sandbox", "no docker", 0, Reads.NONE, List.of());
            }
        };
    }

    // ── What came of a question ──────────────────────────────────────

    @Test
    void anAnswerAStopAndACannotTellAreToldApart() throws Exception {
        assertThat(sit("one")).isEmpty();
        assertThat(outcomes("one")).isEqualTo(Map.ofEntries(Map.entry("T1 PLAIN 1", Outcome.ANSWER),
                Map.entry("T1 QUERY 1", Outcome.ANSWER), Map.entry("T1 PROGRAM 1", Outcome.ANSWER),
                Map.entry("T5 PLAIN 1", Outcome.ANSWER), Map.entry("T5 QUERY 1", Outcome.ANSWER),
                Map.entry("T5 PROGRAM 1", Outcome.NO_ANSWER), Map.entry("T7 PLAIN 1", Outcome.SAYS_IT_CANT),
                Map.entry("T7 QUERY 1", Outcome.SAYS_IT_CANT), Map.entry("T7 PROGRAM 1", Outcome.SAYS_IT_CANT),
                Map.entry("T1 QUERY 2", Outcome.ANSWER), Map.entry("T1 PROGRAM 2", Outcome.ANSWER),
                Map.entry("T5 QUERY 2", Outcome.ANSWER)));
        assertThat(result("one", "T5 PROGRAM 1").text()).isEqualTo("2 tries, and none came to its end");
        assertThat(result("one", "T5 PROGRAM 1").stops()).containsExactly("KeyError: ours", "KeyError: ours");
    }

    @Test
    void aProgramThatStopsInTheSecondMonthIsNoAnswerThere() throws Exception {
        try (Results results = open("second", 1.00)) {
            exam(results).sit(set, setup());
            exam(results).repeat(new Queries(SECOND), new Language() {
                private final Language other = programs("11");

                @Override
                public String noun() {
                    return other.noun();
                }

                @Override
                public String block() {
                    return other.block();
                }

                @Override
                public String prompt() {
                    return "";
                }

                @Override
                public Attempt run(String code) {
                    return other.run("stops");
                }
            });
        }
        assertThat(result("second", "T1 PROGRAM 2").outcome()).isEqualTo(Outcome.NO_ANSWER);
        assertThat(result("second", "T1 PROGRAM 2").text()).isEqualTo("KeyError: ours");
    }

    /** What a version does to itself is its result, and the result says which of them it was. */
    @Test
    void anEmptyReplyOneThatIsCutOffAndAUsedUpLimitAreNoAnswer() throws Exception {
        plainSays(request -> ScriptedModel.reply(" "));
        assertThat(sit("empty")).isEmpty();
        assertThat(result("empty", "T1 PLAIN 1").text()).isEqualTo("the reply was empty");

        plainSays(request -> new ModelResponse("scripted", "Eight boxes: 5026, 50", "", List.of(), FinishReason.LENGTH,
                new Usage(0, 1200, 0, 0), 0, -1, 0));
        assertThat(sit("cut")).isEmpty();
        assertThat(result("cut", "T1 PLAIN 1").text()).isEqualTo("the reply was cut off at its limit");

        plainSays(request -> ScriptedModel.toolCall("get_customer", "{\"customer\": \"C-287\"}"));
        assertThat(sit("steps")).isEmpty();
        assertThat(result("steps", "T1 PLAIN 1").text()).isEqualTo("the run has used its 8 model calls");

        window = 8_192;
        plainSays(request -> ScriptedModel.toolCall("list_deliveries", WHOLE_MONTH));
        assertThat(sit("window")).isEmpty();
        assertThat(result("window", "T1 PLAIN 1").text()).endsWith(" for the reply don't fit the window of 8192");

        window = 32_768;
        model.respondWith(request -> {
            if (request.purpose().equals("query")) {
                throw new ModelException(Kind.MALFORMED_TOOL_CALL, "Ollama returned 500", null);
            }
            return reply(request);
        });
        assertThat(sit("garbled")).as("the provider answered: it is the model's own doing").isEmpty();
        assertThat(result("garbled", "T1 QUERY 1").outcome()).isEqualTo(Outcome.NO_ANSWER);
        assertThat(result("garbled", "T1 QUERY 1").text()).isEqualTo("it wrote a tool call that can't be read");

        for (String file : List.of("empty", "cut", "steps", "window")) {
            assertThat(outcomes(file).get("T1 PLAIN 1")).as(file).isEqualTo(Outcome.NO_ANSWER);
            assertThat(outcomes(file)).as("the others are asked all the same").hasSize(12);
        }
    }

    // ── What says nothing about a version ────────────────────────────

    @Test
    void withoutAModelItStopsAndSavesNothing() throws Exception {
        model.respondWith(request -> {
            throw new ModelException(Kind.RETRYABLE, "no answer from Ollama", null);
        });
        assertThatThrownBy(() -> sit("away")).isInstanceOf(NoResult.class)
                .hasMessageContainingAll("goes on from here", "Missing: ", "no answer from Ollama");
        assertThat(model.received()).as("a look whether it is there, and one question four times").hasSize(5);
        assertThat(saved("away")).isEmpty();

        model.respondWith(ExamTest::reply);
        sit("away");
        assertThat(saved("away")).as("it carries on").hasSize(12);
        int asked = model.received().size();
        sit("away");
        assertThat(saved("away")).hasSize(12);
        assertThat(model.received()).as("nothing is asked twice").hasSize(asked);
    }

    /** The plain version's requests are ten times as long as the others, so a rate limit meets them first. */
    @Test
    void aRateLimitThatOnlyOneVersionMeetsIsNotItsResult() throws Exception {
        plainSays(request -> {
            throw new ModelException(Kind.RETRYABLE, "Claude returned 429 RATE_LIMIT_ERROR", null);
        });
        assertThatThrownBy(() -> sit("limited")).isInstanceOf(NoResult.class).hasMessageContaining("PLAIN: Claude returned 429");
        assertThat(saved("limited")).noneMatch(one -> one.version() == Version.PLAIN);
    }

    /** With a retry inside the run the answer comes, but later, for more money, and with a call less for the version. */
    @Test
    void aQuestionWithAnOutageInItIsAskedAgainFromTheBeginning() throws Exception {
        retry = new Retry(3, Duration.ZERO, Duration.ZERO);
        int[] calls = new int[1];
        plainSays(request -> {
            if (request.messages().get(1).content().contains(LATE) && ++calls[0] <= 2) {
                throw new ModelException(Kind.RETRYABLE, "Ollama returned 500", null);
            }
            return calls[0] == 3 ? ScriptedModel.reply("") : reply(request);
        });
        assertThat(sit("again")).isEmpty();
        assertThat(result("again", "T1 PLAIN 1").text()).isEqualTo("Fourteen.");

        calls[0] = 0;
        retry = new Retry(8, Duration.ZERO, Duration.ZERO);
        plainSays(request -> {
            if (request.messages().get(1).content().contains(LATE) && ++calls[0] <= 7) {
                throw new ModelException(Kind.RETRYABLE, "Ollama returned 500", null);
            }
            return calls[0] == 8 ? ScriptedModel.toolCall("get_customer", "{}") : reply(request);
        });
        assertThat(sit("used-up")).isEmpty();
        assertThat(result("used-up", "T1 PLAIN 1").text()).as("the outages took the run's calls").isEqualTo("Fourteen.");
    }

    @Test
    void whatTheProviderRefusesIsMissingAndTheOthersAreAsked() throws Exception {
        plainSays(request -> {
            if (request.messages().get(1).content().contains(LATE)) {
                throw new ModelException(Kind.REJECTED, "Claude refused to answer", null);
            }
            return reply(request);
        });
        assertThat(sit("refused")).containsExactly("T1 PLAIN: Claude refused to answer");
        assertThat(saved("refused")).hasSize(11);
        assertThat(ExamTable.missing(set, saved("refused"))).containsExactly("T1 PLAIN");

        model.respondWith(request -> {
            throw new ModelException(Kind.REJECTED, "Claude returned 401", null);
        });
        assertThatThrownBy(() -> sit("wrong-key")).as("it refuses everything").isInstanceOf(NoResult.class);
        assertThat(saved("wrong-key")).isEmpty();
    }

    @Test
    void aBudgetThatIsUsedUpIsNotAResultEither() throws Exception {
        runs = new Runs(0.0015, 8);
        plainSays(request -> ScriptedModel.toolCall("list_deliveries", WHOLE_MONTH));
        assertThat(sit("poor")).hasSize(3).allMatch(one -> one.contains(" PLAIN: the run has committed $"));
        assertThat(saved("poor")).hasSize(9).noneMatch(one -> one.version() == Version.PLAIN);
    }

    @Test
    void withoutDockerItStopsAndSavesNothingInEitherMonth() throws Exception {
        try (Results results = open("docker", 1.00)) {
            Exam exam = new Exam(gateway(), new ToolLoop(gateway(), Shop.TOOLS, Door::new), new Queries(MARCH),
                    programs("no docker"), runs, results, Duration.ZERO);
            assertThatThrownBy(() -> exam.sit(set, setup())).isInstanceOf(NoResult.class).hasMessageContaining("start Docker");
            assertThat(results.results()).noneMatch(one -> one.id().equals("T1") && one.version() == Version.PROGRAM);

            exam(results).sit(set, setup());
            assertThatThrownBy(() -> exam(results).repeat(new Queries(SECOND), programs("no docker"))).isInstanceOf(NoResult.class);
            assertThat(results.results()).noneMatch(one -> one.month() == 2 && one.version() == Version.PROGRAM);
        }
    }

    // ── What it cost ─────────────────────────────────────────────────

    /** The model takes 30 ms here, and the program 60: a person waits for both. */
    @Test
    void theSecondsAreTheWholeWaitAndTheTokensAreTheModels() throws Exception {
        model.respondWith(request -> {
            sleep(model.received().size() == 1 ? 1_000 : 30);
            return reply(request);
        });
        sit("cost");
        Cost cost = result("cost", "T1 PROGRAM 1").cost();
        assertThat(saved("cost")).as("the first call loads the model, before any question")
                .allMatch(one -> one.cost().modelSeconds() < 1);
        assertThat(cost.modelSeconds()).isGreaterThanOrEqualTo(0.030);
        assertThat(cost.seconds() - cost.modelSeconds()).as("the program's part").isGreaterThanOrEqualTo(0.059); // rounded
        assertThat(cost.calls()).isEqualTo(1);
        assertThat(cost.inputTokens()).as("a question").isBetween(5L, 40L);
        assertThat(cost.outputTokens()).isEqualTo(ScriptedModel.reply("```python\ncount\n```").usage().outputTokens());
        assertThat(cost.usd()).isEqualTo((0.10 * cost.inputTokens() + 0.50 * cost.outputTokens()) / 1e6,
                offset(1e-12));
        assertThat(result("cost", "T1 PROGRAM 2").cost()).isEqualTo(Cost.NOTHING);
        assertThat(result("cost", "T5 PROGRAM 1").cost().calls()).isEqualTo(2);
    }

    // ── The reader ───────────────────────────────────────────────────

    /** The reader sees no version. A grade belongs to one answer to one question with one key. */
    @Test
    void aGradeBelongsToTheAnswerThatItWasGivenFor() throws Exception {
        sit("graded");
        ReadersSheet sheet = ReadersSheet.of(set, saved("graded"));
        Path file = folder.resolve("sheet.json");
        sheet.write(file);
        assertThat(Files.readString(file)).doesNotContain("PLAIN", "QUERY", "PROGRAM", "SELECT", "scripted")
                .contains("RIGHT: it names every customer");
        assertThat(sheet.answers()).extracting(Entry::rightAnswer)
                .containsOnly("15", "11", "None", "5031 | 130", "The data can't tell: complaints aren't recorded");
        assertThat(sheet.answers()).as("two versions said the same to T7").hasSize(10)
                .isSortedAccordingTo(Comparator.comparing(Entry::id));

        Map<String, String> grades = new HashMap<>();
        for (Entry one : sheet.answers()) {
            boolean right = one.rightAnswer().startsWith("The data can't") || one.answer().contains(one.rightAnswer())
                    || one.answer().contains("5031");
            grades.put(one.id(), right ? "RIGHT" : "WRONG");
        }
        try (Results results = open("graded", 1.00)) {
            assertThat(ExamTable.print(set, results, grades(grades)))
                    .contains("| Without the fix: rows into the context | 2 | 1 | 0 | 0 | - |",
                            "| The rival: one query | 3 | 0 | 0 | 0 | 1 of 2 |", "| The module: a program | 2 | 0 | 0 | 1 | 0 of 1 |")
                    .noneMatch(line -> line.contains("INCOMPLETE"));
        }

        plainSays(request -> ScriptedModel.reply("Sixteen."));
        sit("another-run");
        ReadersSheet another = ReadersSheet.of(set, saved("another-run"));
        assertThatThrownBy(() -> another.grades(grades(grades))).as("yesterday's grades").isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("has no grade for the answers [").hasMessageContaining("aren't in these results: [");

        String first = sheet.answers().getFirst().id();
        grades.remove(first);
        assertThatThrownBy(() -> sheet.grades(grades(grades))).hasMessageContaining("no grade for the answers [" + first + "]");
        grades.put(first, "RIGHT");
        assertThat(sheet.grades(grades(grades))).hasSize(10).containsEntry(first, Grade.RIGHT);
        grades.put("11", "RIGHT");
        assertThatThrownBy(() -> sheet.grades(grades(grades))).hasMessageContaining("aren't in these results: [11]");
    }

    /** 38 right ids on one line: with the last four cut off, the reader would call them wrong. */
    @Test
    void theReaderSeesTheWholeAnswer() {
        String ids = "5026, ".repeat(38).strip() + "\n" + "x\n".repeat(80) + "the last line";
        ReadersSheet sheet = ReadersSheet.of(set, List.of(new Result("T1", Version.PLAIN, 1, Outcome.ANSWER, ids, null, List.of(),
                Cost.NOTHING)));
        assertThat(sheet.answers()).singleElement().satisfies(one -> assertThat(one.answer())
                .startsWith("  | " + "5026, ".repeat(38).strip() + "\n").endsWith("\n  | the last line"));
    }

    @Test
    void theTableOfAnUnfinishedExamSaysWhatIsMissingAndAnotherKeyFileIsRefused() throws Exception {
        try (Results results = open("unfinished", 1.00)) {
            results.begin(setup());
            results.save(new Result("T7", Version.QUERY, 1, Outcome.NO_ANSWER, "", null, List.of(), Cost.NOTHING));
            assertThat(ExamTable.print(set, results, grades(Map.of()))).anySatisfy(line -> assertThat(line)
                    .startsWith("INCOMPLETE").endsWith("Missing: T1 PLAIN, T1 QUERY, T1 PROGRAM, T5 PLAIN, T5 QUERY, T5 PROGRAM, "
                            + "T7 PLAIN, T7 PROGRAM"));
            ExamSet other = new ExamSet("tuning", set.questions().subList(0, 2));
            assertThatThrownBy(() -> ExamTable.print(other, results, grades(Map.of())))
                    .hasMessageContaining("these results belong to key file " + set.hash());
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────

    private void plainSays(Function<ModelRequest, ModelResponse> plain) {
        model.respondWith(request -> request.purpose().equals("plain") ? plain.apply(request) : reply(request));
    }

    private List<String> sit(String file) throws IOException {
        try (Results results = open(file, 1.00)) {
            List<String> missing = exam(results).sit(set, setup());
            exam(results).repeat(new Queries(SECOND), programs("11"));
            return missing;
        }
    }

    private Exam exam(Results results) {
        return new Exam(gateway(), new ToolLoop(gateway(), Shop.TOOLS, Door::new), new Queries(MARCH), programs("15"), runs,
                results, Duration.ZERO);
    }

    private ModelGateway gateway() {
        return new ModelGateway(model, new Price(0.10, 0.50, 0.01), window, retry);
    }

    private Results.Setup setup() {
        return new Results.Setup("scripted", "s", "c", set.hash(), 7, LocalDate.EPOCH);
    }

    private Results open(String file, double capUsd) throws IOException {
        return Results.open(folder.resolve(file + ".jsonl"), capUsd);
    }

    private List<Result> saved(String file) throws IOException {
        return Results.read(folder.resolve(file + ".jsonl")).results();
    }

    private Map<String, Outcome> outcomes(String file) throws IOException {
        Map<String, Outcome> outcomes = new HashMap<>();
        saved(file).forEach(one -> outcomes.put(one.id() + " " + one.version() + " " + one.month(), one.outcome()));
        return outcomes;
    }

    private Result result(String file, String which) throws IOException {
        return saved(file).stream().filter(one -> which.equals(one.id() + " " + one.version() + " " + one.month()))
                .findFirst().orElseThrow();
    }

    private Path grades(Map<String, String> grades) throws IOException {
        StringBuilder json = new StringBuilder("{");
        grades.forEach((id, grade) -> json.append(json.length() > 1 ? ", " : "").append('"').append(id)
                .append("\": \"").append(grade).append('"'));
        return Files.writeString(folder.resolve("grades.json"), json + "}");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
