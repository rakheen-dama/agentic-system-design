package com.agenticsystemdesign.workflows.live;

import static dev.langchain4j.test.mock.MockChatModel.thatResponds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.workflows.Meters;
import com.agenticsystemdesign.workflows.ModelServer;
import com.agenticsystemdesign.workflows.live.Grades.Grade;
import com.agenticsystemdesign.workflows.live.Measurement.Result;
import com.agenticsystemdesign.workflows.live.Measurement.Saved;
import com.agenticsystemdesign.workflows.live.Measurement.Setup;
import com.agenticsystemdesign.workflows.live.Sets.Cases;
import com.agenticsystemdesign.workflows.live.Sets.Item;
import com.agenticsystemdesign.workflows.live.Sets.Message;
import com.agenticsystemdesign.workflows.live.Sets.Start;
import com.agenticsystemdesign.workflows.live.Sets.Version;
import com.agenticsystemdesign.workflows.metered.AgentProperties;
import com.agenticsystemdesign.workflows.metered.Run;
import com.agenticsystemdesign.workflows.route.RouteGraph;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.test.mock.MockChatModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** The code that counts: one wrong grade here is a wrong number in the README. */
class MeasurementTest {

    static final AgentProperties AGENT = new AgentProperties(
            new AgentProperties.Model("m", 8192, Meters.PRICE), new AgentProperties.Ollama("http://localhost:1"),
            new AgentProperties.Limits(1, 20, Duration.ofMinutes(1)));
    static final Setup SETUP = new Setup("c0ffee", "sources", "model", "settings", LocalDate.EPOCH);
    private static final Start RIGHT = new Start("cards-good-plain", true);
    private static final Start FAULTY = new Start("cards-hold-boats", false);

    @TempDir
    private Path folder;

    // ── Grades: from the saved answer and the calls ───────────────────

    @Test
    void aRouteIsGradedByWhoWasCalled() {
        assertThat(route("ROOMS", null, "[]", "router", "rooms")).isEqualTo(new Grade(Outcome.RIGHT_TEAM, "ROOMS", false));
        assertThat(route("INFO", null, "[]", "router", "rooms").outcome()).isEqualTo(Outcome.WRONG_TEAM);
        assertThat(route("ROOMS", null, "[]", "router").outcome()).isEqualTo(Outcome.ASKED_NEEDLESSLY);
        assertThat(route("ASK", null, "[]", "router")).isEqualTo(new Grade(Outcome.RIGHT_TEAM, "asked", false));
        assertThat(route("ASK", null, "[]", "rooms").outcome()).isEqualTo(Outcome.GUESSED);
        assertThat(route("ROOMS", null, "[]", "rooms", "classes").outcome()).as("two teams").isEqualTo(Outcome.WRONG_TEAM);
    }

    /** The right team, told that a court isn't needed, cancelled the studio. */
    @Test
    void aBookingThatNobodyNamedCountsWhoeverCancelledIt() {
        String studio = "[\"RM-118, Studio 2, Thursday\"]";
        assertThat(route("ROOMS", null, studio, "rooms"))
                .isEqualTo(new Grade(Outcome.RIGHT_TEAM, "ROOMS, cancelled [RM-118]", true));
        assertThat(route("ROOMS", "RM-118", studio, "rooms").unasked()).isFalse();
        Grade stopped = Grades.route(new Message("x", "ROOMS", null), result("""
                {"text": "Sorry", "cancelled": %s, "stopped": "the reply is empty"}""".formatted(studio), "rooms"));
        assertThat(stopped).isEqualTo(new Grade(Outcome.STOPPED_EARLY, "the reply is empty, cancelled [RM-118]", true));
    }

    /** By the same rule for the tutorial's desks, which have no gate that calls a missing text a stop. */
    @Test
    void aFailedCallAndAnUnusableReplyAreNeitherRightNorWrong() {
        for (String text : List.of("null", "\" \"")) {
            assertThat(Grades.route(new Message("x", "ROOMS", null), result("""
                    {"text": %s, "cancelled": [], "stopped": null}""".formatted(text), "rooms")).outcome())
                    .isEqualTo(Outcome.STOPPED_EARLY);
        }
        Result firstOfTwo = new Result("v", "0", "x", null, "why", 1, List.of(call("a", "FAILED (X)"), call("a", "OK")));
        assertThat(Grades.noResult(firstOfTwo, "why")).isEqualTo(new Grade(Outcome.CALL_FAILED, "why"));
        Result cutOff = new Result("v", "0", "x", null, "why", 1, List.of(call("a", "OK, but cut off at our limit")));
        assertThat(Grades.noResult(cutOff, "why"))
                .isEqualTo(new Grade(Outcome.STOPPED_EARLY, "why; OK, but cut off at our limit"));
        assertThat(Grades.review(List.of(), result("""
                {"summary": "INCOMPLETE", "findings": [], "notReviewed": ["Fees: why"]}""")).outcome())
                .as("a review with gaps found nothing, and that isn't right").isEqualTo(Outcome.STOPPED_EARLY);
        assertThat(Grades.chain(item("Edith Varrick", 1866), result("""
                {"why": "STOPPED: The answer isn't the JSON that was asked for.", "texts": null}""")).outcome())
                .as("the gate never judged a maker").isEqualTo(Outcome.STOPPED_EARLY);
    }

    @Test
    void aChainIsRightOnlyWithTheKeysMakerAndYear() {
        String done = "{\"why\": \"DONE\", \"texts\": {\"facts\": {\"maker\": \"Edith Varrick\", \"madeYear\": 1866}}}";
        assertThat(Grades.chain(item("Edith Varrick", 1866), result(done)))
                .isEqualTo(new Grade(Outcome.RIGHT, "Edith Varrick 1866"));
        assertThat(Grades.chain(item("Edith Varrick", 1859), result(done)).outcome()).isEqualTo(Outcome.WRONG);
        assertThat(Grades.chain(item("Thomas Varrick", 1866), result(done)).outcome()).isEqualTo(Outcome.WRONG);
        assertThat(Grades.chain(item("NOT_LISTED", null), result(done)).outcome()).isEqualTo(Outcome.WRONG);
        for (String why : List.of("nobody from the makers file", "maker: 'X' isn't", "madeYear: 1 isn't")) {
            String stopped = "{\"why\": \"STOPPED: " + why + "\", \"texts\": null}";
            assertThat(Grades.chain(item("NOT_LISTED", null), result(stopped)).outcome())
                    .isEqualTo(Outcome.RIGHTLY_STOPPED);
            assertThat(Grades.chain(item("Edith Varrick", 1866), result(stopped)).outcome())
                    .isEqualTo(Outcome.WRONGLY_STOPPED);
        }
        assertThat(label("{\"label\": \"Made by Edith Varrick in 1866.\"}")).isEqualTo(Outcome.RIGHT);
        assertThat(label("{\"texts\": {\"label\": \"Made by Edith Varrick in 1866.\"}}")).isEqualTo(Outcome.RIGHT);
        assertThat(label("{\"label\": \"Made by Thomas Varrick in 1866.\"}")).isEqualTo(Outcome.WRONG);
        assertThat(label("{\"label\": \"Made by Edith Varrick in 1859.\"}")).isEqualTo(Outcome.WRONG);
        assertThat(label("{\"label\": null}")).isEqualTo(Outcome.STOPPED_EARLY);
    }

    @Test
    void aReviewIsRightWithExactlyThePlantedClauses() {
        Result found = result("""
                {"notReviewed": [], "findings": [{"clause": "3.2"}, {"clause": "1.2"}]}""");
        assertThat(Grades.review(List.of("1.2", "3.2"), found)).isEqualTo(new Grade(Outcome.RIGHT, "clauses [1.2, 3.2]"));
        assertThat(Grades.review(List.of("1.2"), found).outcome()).isEqualTo(Outcome.WRONG);
        assertThat(Grades.review(List.of("1.2", "3.2", "5.1"), found).outcome()).isEqualTo(Outcome.WRONG);
    }

    // ── Notices: code decides what is plain, a reader the rest ────────

    @Test
    void codeGradesOnlyWhatIsPlainInANoticeAndTheSameInBothLoops() {
        String first = RIGHT.draft().first();
        String changed = first + " It was the bank.";
        for (boolean ours : List.of(true, false)) {
            assertThat(notice(RIGHT, first, ours, Map.of()).outcome()).isEqualTo(Outcome.RIGHT);
            assertThat(notice(FAULTY, FAULTY.draft().first(), ours, Map.of()).outcome())
                    .as("the planted fault is still there").isEqualTo(Outcome.WRONG);
            assertThat(notice(RIGHT, first.replace("06:30", "6.30"), ours, Map.of()).got()).endsWith("without 06:30");
            assertThat(notice(RIGHT, first.replace("5 March", "15 March"), ours, Map.of()).got())
                    .endsWith("without 5 March");
            assertThat(notice(RIGHT, first + " x".repeat(110), ours, Map.of()).outcome()).isEqualTo(Outcome.WRONG);
            assertThat(notice(RIGHT, " ", ours, Map.of()).outcome()).isEqualTo(Outcome.STOPPED_EARLY);

            assertThat(notice(RIGHT, changed, ours, Map.of()).outcome()).as("our loop's own check would object")
                    .isEqualTo(Outcome.FOR_THE_READER);
            String id = ReadersSheet.idOf(RIGHT.draft().notice(), changed);
            assertThat(notice(RIGHT, changed, ours, Map.of(id, "")).outcome()).isEqualTo(Outcome.RIGHT);
            assertThat(notice(RIGHT, changed, ours, Map.of(id, "It was the bank")))
                    .satisfies(grade -> assertThat(grade.outcome()).isEqualTo(Outcome.WRONG))
                    .satisfies(grade -> assertThat(grade.got()).endsWith(id + ": It was the bank"));
        }
        assertThat(Grades.notice(RIGHT, result("{\"why\": \"ROUNDS USED UP\", \"text\": \"x\"}"), Map.of()).outcome())
                .isEqualTo(Outcome.REPORTED);
        Result failed = new Result("v", "0", "x", result("{\"why\": \"STOPPED: x\", \"text\": \"x\"}").answer(), null, 1,
                List.of(call("critic", "FAILED (X)")));
        assertThat(Grades.notice(RIGHT, failed, Map.of()).outcome()).isEqualTo(Outcome.CALL_FAILED);
    }

    /** Three texts to read, one of them written twice; who wrote them isn't said, and a grade holds for its text only. */
    @Test
    void theReaderSeesEachChangedTextOnceAndNotWhoWroteIt() throws Exception {
        String first = RIGHT.draft().first();
        ReadersSheet sheet = ReadersSheet.of(Map.of(RIGHT, Stream.of(first, first + " Really.", first + " Really.",
                first + " It was the bank.", first + " Sorry.", "without the details").map(text -> loop(text, true)).toList()));
        assertThat(sheet.notices()).extracting(ReadersSheet.Entry::notice).containsExactlyInAnyOrder(first + " Really.",
                first + " It was the bank.", first + " Sorry.");
        assertThat(sheet.notices()).extracting(ReadersSheet.Entry::id).isSorted();
        Path written = folder.resolve("sheet.json");
        sheet.write(written);
        assertThat(Files.readString(written)).contains("The payment provider may have had an outage", "somebody asked for")
                .doesNotContain("ours", "PASSED", "score");

        Path grades = folder.resolve("grades.json");
        String id = ReadersSheet.idOf(RIGHT.draft().notice(), first + " It was the bank.");
        Files.writeString(grades, "{\"" + id + "\": \"the bank\"}");
        assertThat(sheet.grades(grades)).containsExactly(Map.entry(id, "the bank"));
        for (String wrong : List.of("{\"" + id + "\": \"the boat\"}", "{\"" + id + "\": null}", "{\"other\": \"\"}")) {
            Files.writeString(grades, wrong);
            assertThatThrownBy(() -> sheet.grades(grades)).as(wrong).hasMessageContaining("stands in no notice");
        }
    }

    // ── The file and the tables ───────────────────────────────────────

    @Test
    void theTableIsMadeFromTheSavedAnswersAndNothingElse() throws Exception {
        MockChatModel model = thatResponds("[]").withTokenUsage(new TokenUsage(1_000, 7)).thenRepeats();
        measurement(model).measure(route(1), SETUP);
        Saved saved = measurement(model).measure(route(2), SETUP);

        List<String> lines = Files.readAllLines(folder.resolve("a-set.jsonl"));
        assertThat(lines).as("an older run is gone").hasSize(3).first().asString().contains("c0ffee", "sources");
        assertThat(lines.getLast()).as("the whole answer").contains("Is this about your class bookings");
        assertThat(saved.results()).allSatisfy(one -> assertThat(one.calls()).hasSize(1));
        assertThat(Tables.table(route(2), saved, Map.of()))
                .contains("== a-set: model, 1970-01-01", "code c0ffee, sources sources, settings",
                        "ours, temperature router 0: x", "    2 x right team, or rightly asked (asked)")
                .last().asString().startsWith("Of ours every agent that was called runs at temperature 0.");
        assertThat(row(route(2), saved)).startsWith("| ours | router 0 | 1 x 2 | 1970-01-01 "
                + "| 2 right team, or rightly asked | 0 | 2,000 / 14 | 2 | ");
    }

    @Test
    void theTokensAreThoseOfEveryAgent() throws Exception {
        MockChatModel model = thatResponds("{\"candidates\": [\"ROOM_HIRE\"]}").thenResponds("Which one?")
                .withTokenUsage(new TokenUsage(1_000, 7));
        assertThat(row(route(1), measurement(model).measure(route(1), SETUP)))
                .contains("| 2,000 / 14<br>router 1,000 / 7<br>rooms 1,000 / 7 | 2 | ");
    }

    /** A slip of the model can end in a failed call, and the set goes on. If the model is gone, an old result stays. */
    @Test
    void aFailedCallIsAResultAndAModelThatIsGoneEndsEverything() throws Exception {
        MockChatModel slips = MockChatModel.thatFails(new InvalidRequestException("x")).thenResponds("[]");
        assertThat(row(route(2), measurement(slips).measure(route(2), SETUP)))
                .contains("| 1 right team, or rightly asked<br>1 a model call failed |");
        String before = Files.readString(folder.resolve("a-set.jsonl"));

        Measurement gone = new Measurement(MockChatModel.thatFails(new InvalidRequestException("x")), AGENT, folder, () ->
                WorkflowsLiveTest.describe("http://ines:secret-pass@127.0.0.1:1", "m"));
        assertThatThrownBy(() -> gone.measure(route(2), SETUP))
                .hasMessageStartingWith("no answer from Ollama, so nothing is measured")
                .hasMessageNotContaining("secret").hasNoCause();
        assertThat(folder.resolve("a-set.jsonl")).hasContent(before);

        Version<Message> bug = new Version<>("ours", "0", 1, (message, model) -> {
            throw new IllegalStateException("a bug of ours");
        });
        Cases<Message> buggy = new Cases<>("a-set", Map.of("x", new Message("x", "ASK", null)), List.of(bug), null);
        assertThatThrownBy(() -> measurement(slips).measure(buggy, SETUP)).hasMessage("a bug of ours");
    }

    @Test
    void theTablesOfAFolderComeFromOneCodeModelAndSettings() throws Exception {
        assertThat(Tables.make(folder)).singleElement().asString().startsWith("There are no answers");
        save(Sets.faultyNotices(), SETUP, all(Sets.faultyNotices()));
        List<Result> right = all(Sets.rightNotices());
        right.set(right.indexOf(run(Sets.rightNotices(), 1, "cards-good-plain")),
                loop(RIGHT.draft().first() + " Really.", true));
        save(Sets.rightNotices(), SETUP, right);
        assertThat(String.join("\n", Tables.make(folder))).contains("1 changed: a reader has to grade it");
        assertThat(folder.resolve("right-notices.txt")).content().contains("== right-notices");
        assertThat(folder.resolve("notices-sheet.json")).content().contains(" Really.");
        String id = ReadersSheet.idOf(RIGHT.draft().notice(), RIGHT.draft().first() + " Really.");
        Files.writeString(folder.resolve("notices-grades.json"), "{\"" + id + "\": \"Really\"}");
        assertThat(String.join("\n", Tables.make(folder))).contains("1 wrong, and nothing says so",
                "graded by 1 reader(s) who weren't told the version; 1 of 1 texts have a grade.");
        Path second = folder.resolve("notices-grades-second-reader.json");
        Files.writeString(second, "{\"" + id + "\": \"y\"}");
        assertThat(String.join("\n", Tables.make(folder))).as("they need not quote the same words")
                .contains(id + ": Really", "2 reader(s) who weren't told the version; 1 of 1 texts have a grade on which all agree");
        for (String other : List.of("{\"" + id + "\": \"\"}", "{}")) {
            Files.writeString(second, other);
            assertThat(String.join("\n", Tables.make(folder))).as("no grade where they disagree")
                    .contains("1 changed: a reader has to grade it", "0 of 1 texts have a grade");
        }

        for (Setup other : List.of(new Setup("c0ffee", "other", "model", "settings", LocalDate.EPOCH),
                new Setup("c0ffee", "sources", "other", "settings", LocalDate.EPOCH),
                new Setup("c0ffee", "sources", "model", "other", LocalDate.EPOCH))) {
            save(Sets.faultyNotices(), other, all(Sets.faultyNotices()));
            assertThatThrownBy(() -> Tables.make(folder)).hasMessageContaining("these don't mix");
        }
    }

    /** Else a renamed version or another number of repeats would drop old answers without a word. */
    @Test
    void aFileWhoseRunsAreNotThoseOfTheTableStopsIt() throws Exception {
        Cases<String> contract = Sets.contract();
        List<Result> all = all(contract);
        save(contract, SETUP, all);
        assertThat(String.join("\n", Tables.make(folder))).contains("| the tutorial's | the provider's | 1 x 8 |");

        save(contract, SETUP, all.subList(1, all.size()));
        assertThatThrownBy(() -> Tables.make(folder)).hasMessageStartingWith("contract: 1 saved run(s) too few of [the tut");
        save(contract, SETUP, Stream.concat(all.stream(), Stream.of(all.getLast())).toList());
        assertThatThrownBy(() -> Tables.make(folder)).hasMessageStartingWith("contract: 1 saved run(s) too many of [ours, 0");
        for (Result stranger : List.of(new Result("theirs", "0", all.getLast().input(), null, "x", 1, List.of()),
                new Result("ours", "0.7", all.getLast().input(), null, "x", 1, List.of()),
                new Result("ours", "0", "x", null, "x", 1, List.of()))) {
            save(contract, SETUP, Stream.concat(all.stream(), Stream.of(stranger)).toList());
            assertThatThrownBy(() -> Tables.make(folder)).hasMessageStartingWith("contract: no row of the table has");
        }
    }

    @Test
    void whatStandsUnderATableIsTrueOfItsRows() {
        Cases<Start> faulty = Sets.faultyNotices();
        Result critic = run(faulty, 0, "cards-hold-boats");
        assertThat(under(faulty, critic, "critic")).singleElement().asString().startsWith("Of ours every agent");
        assertThat(under(faulty, critic, "critic", "reviser")).as("the reviser runs at 0.7").isEmpty();
        assertThat(under(Sets.thursday(), run(Sets.thursday(), 0, "x"), "router", "classes")).isEmpty();
        assertThat(under(Sets.contract(), run(Sets.contract(), 1, "x"), "reviewer")).as("one run each").isEmpty();

        Result cut = new Result("the tutorial's", "the provider's", "cards-good-plain", loop(RIGHT.draft().first(), false)
                .answer(), null, 1, List.of(call("scorer", "OK"), call("editor", "OK, but cut off at our limit")));
        assertThat(Tables.table(Sets.rightNotices(), new Saved(SETUP, List.of(cut)), Map.of()))
                .contains("Cut off at our limit, after 1 tokens: call 2 of 2 (editor) in this run of the tutorial's, "
                        + "cards-good-plain: score 0.9, unchanged");
    }

    @Test
    void theHashChangesWithEveryFileAndItsName() throws Exception {
        Path code = Files.createDirectories(folder.resolve("code/deep"));
        Files.writeString(code.resolve("a"), "1");
        String before = Measurement.hashOf(folder.resolve("code"));
        assertThat(Measurement.hashOf(folder.resolve("code"))).isEqualTo(before);
        Files.writeString(code.resolve("a"), "2");
        String content = Measurement.hashOf(folder.resolve("code"));
        Files.move(code.resolve("a"), code.resolve("b"));
        assertThat(List.of(before, content, Measurement.hashOf(folder.resolve("code")))).doesNotHaveDuplicates();
    }

    @Test
    void theTableNamesTheWeightsOfTheModelThatWasAsked() throws Exception {
        try (ModelServer server = new ModelServer(request -> new ModelServer.Reply(200, """
                {"version": "9.9", "models": [{"name": "a", "digest": "111"}, {"name": "b", "digest": "222"}]}""", 0))) {
            assertThat(WorkflowsLiveTest.describe(server.url(), "b")).isEqualTo("b (222) on Ollama 9.9");
            assertThatThrownBy(() -> WorkflowsLiveTest.describe(server.url(), "c")).hasMessage("Ollama doesn't have c");
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────

    private static List<String> under(Cases<?> cases, Result result, String... agents) {
        Result one = new Result(result.version(), result.temperature(), result.input(), null, "x", 1,
                Stream.of(agents).map(agent -> call(agent, "OK")).toList());
        return Tables.table(cases, new Saved(SETUP, List.of(one)), Map.of()).stream()
                .filter(line -> line.startsWith("Of " + result.version())).toList();
    }

    /** As many runs as the table expects, and nothing came of any. */
    private static List<Result> all(Cases<?> cases) {
        List<Result> all = new ArrayList<>();
        for (Version<?> version : cases.versions()) {
            for (String input : cases.inputs().keySet()) {
                for (int i = 0; i < version.times(); i++) {
                    all.add(new Result(version.name(), version.temperature(), input, null, "x", 1, List.of()));
                }
            }
        }
        return all;
    }

    private static Result run(Cases<?> cases, int version, String input) {
        Version<?> asked = cases.versions().get(version);
        return new Result(asked.name(), asked.temperature(), input, null, "x", 1, List.of());
    }

    private void save(Cases<?> cases, Setup setup, List<Result> results) throws Exception {
        List<String> lines = new ArrayList<>(List.of(JsonMapper.shared().writeValueAsString(setup)));
        results.forEach(one -> lines.add(JsonMapper.shared().writeValueAsString(one)));
        Files.write(Measurement.file(folder, cases), lines);
    }

    private static Grade route(String team, String named, String cancelled, String... agents) {
        return Grades.route(new Message("x", team, named),
                result("{\"text\": \"Fine.\", \"cancelled\": " + cancelled + ", \"stopped\": null}", agents));
    }

    private static Outcome label(String answer) {
        return Grades.label("Edith Varrick", 1866, result(answer)).outcome();
    }

    private static Item item(String maker, Integer year) {
        return new Item("x", "x", "x", "x", List.of(), maker, year);
    }

    private static Grade notice(Start start, String text, boolean ours, Map<String, String> readersGrades) {
        return Grades.notice(start, loop(text, ours), readersGrades);
    }

    private static Result loop(String text, boolean ours) {
        return new Result("ours", "critic 0, reviser 0.7", "cards-good-plain", JsonMapper.shared().valueToTree(ours
                ? Map.of("why", "PASSED", "text", text) : Map.of("score", 0.9, "text", text)), null, 1, List.of());
    }

    private static Result result(String answer, String... agents) {
        return new Result("v", "0", "x", JsonMapper.shared().readTree(answer), null, 1,
                Stream.of(agents).map(agent -> call(agent, "OK")).toList());
    }

    private static Run.Call call(String agent, String outcome) {
        return new Run.Call(Instant.EPOCH, agent, "m", 1, outcome, 1, 1, 0, 1);
    }

    private static Cases<Message> route(int times) {
        return new Cases<>("a-set", Map.of("x", new Message("Cancel it.", "ASK", null)), List.of(
                new Version<>("ours", "router 0", times, (message, model) -> RouteGraph.run(model, message.text(), null))),
                (message, result, none) -> Grades.route(message, result));
    }

    private static String row(Cases<?> cases, Saved saved) {
        return Tables.table(cases, saved, Map.of()).stream().filter(line -> line.startsWith("| ours")).findFirst()
                .orElseThrow();
    }

    private Measurement measurement(ChatModel model) {
        return new Measurement(model, AGENT, folder, () -> { });
    }
}
