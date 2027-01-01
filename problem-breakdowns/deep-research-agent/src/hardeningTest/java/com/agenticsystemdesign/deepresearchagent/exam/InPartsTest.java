package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.exam.Result.By;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Stop;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.gateway.AgentProperties;
import com.agenticsystemdesign.deepresearchagent.gateway.AnthropicModel;
import com.agenticsystemdesign.deepresearchagent.gateway.Retry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ArrayNode;

/** Claude Sonnet 5.6 is dear: two versions first, the agent later, one question to begin with, and a table of what is there. */
class InPartsTest {

    private static final String SONNET = "claude-sonnet-5-6";
    private static final Sitting SITTING = Sitting.of(SONNET);
    private static final List<Who> TWO = SITTING.only("MODULE, ONE_PROMPT");
    /** Eight questions, and by its name the exam: so the sentences are printed, too. */
    private static final ExamSet SET = new ExamSet(ExamSet.EXAM, Stream.concat(StreetLightsKey.fourWordings("S2").stream(),
            StreetLightsKey.fourWordings("C3").stream()).toList(), List.of(), List.of());

    @TempDir private Path folder;
    private StubClaude claude;

    @BeforeEach
    void start() throws IOException {
        claude = new StubClaude();
    }

    @AfterEach
    void stop() {
        claude.close();
    }

    private AgentProperties settings(Retry retry) {
        return SITTING.settings(new AgentProperties(new AgentProperties.ModelSettings("anthropic", "q", 8_192, 32_768, Probe.PRICE),
                new AgentProperties.Ollama("x"), new AgentProperties.Anthropic("no key", claude.url(), SONNET), 0.05, 400, Duration.ZERO,
                Duration.ofSeconds(10), retry));
    }

    private ResultsFile file() throws IOException {
        return ResultsFile.open(folder.resolve("exam.jsonl"), new Setup("exam", "s", "webs", SONNET, "s", "abc", "d"));
    }

    private ResultsFile sit(List<Who> asked, int first, double capUsd) throws IOException {
        AnthropicModel model = new AnthropicModel("no key", claude.url(), SONNET, Duration.ofSeconds(10), Recorded.JSON);
        ResultsFile file = file();
        try (Ledger ledger = Ledger.open(folder.resolve("ledger.txt"), capUsd)) {
            new Exam(window -> model, settings(new Retry(4, Duration.ZERO, Duration.ZERO)), ledger, asked).sit(
                    SET.questions().stream().limit(first).toList(), SET.decisions(), file);
        }
        return file;
    }

    private double spent() throws IOException {
        try (Ledger ledger = Ledger.open(folder.resolve("ledger.txt"), 99)) {
            return ledger.spentUsd();
        }
    }

    private String table(ResultsFile file) throws IOException {
        return String.join(" ", ExamTable.print(SET, file, folder)).replaceAll(" +", " ");
    }

    // ── Two first, the agent later ───────────────────────────────────

    @Test
    void theAgentCanBeAskedLaterInTheSameResultsAndOnTheSameLedger() throws IOException {
        sit(TWO, 1, 3);
        assertThat(table(file())).contains("these are 1 of the 8 questions");
        ResultsFile two = sit(TWO, 8, 3);
        assertThat(two.results()).hasSize(16).noneMatch(one -> one.who() == Who.CAREFUL_AGENT);
        String table = table(two);
        assertThat(table).contains("exam: 8 questions", "One careful agent not asked on this model", "The careful agent hasn't been asked")
                .doesNotContain("NaN", "in parts", "one careful agent");
        double paid = spent();
        int sent = claude.received.size();

        ResultsFile three = sit(SITTING.asked(), 8, 3);
        assertThat(three.results()).hasSize(24).startsWith(two.results().toArray(Result[]::new));
        assertThat(claude.received.subList(sent, claude.received.size())).as("nobody else is asked again").allMatch(body ->
                List.of("agent", "answer").contains(StubClaude.purpose(Recorded.JSON.readTree(body))));
        assertThat(spent()).isGreaterThan(paid);
        assertThat(table(three)).contains("one careful agent").doesNotContain("hasn't been asked");
        assertThat(table(three.only(TWO))).as("what was printed is printed again").isEqualTo(table);
    }

    /** What a dead agent of "0 silent mistakes" would be: the best of the simple versions. */
    @Test
    void whoWasNotAskedIsNotTheBestSimpleVersion() throws IOException {
        ResultsFile two = sit(TWO, 8, 3);
        var scores = Score.of(Score.grade(SET.questions(), two));
        assertThat(new Outcomes(scores, true).best()).isNotEqualTo(Score.Line.CAREFUL_AGENT);
        assertThat(String.join(" ", BothCounts.of(Score.grade(SET.questions(), two), true).sentences())).doesNotContain("agent");
    }

    // ── The money ends ───────────────────────────────────────────────

    @Test
    void whenTheMoneyEndsThereIsATableOfWhatEverybodyHasReached() throws IOException {
        assertThatIllegalStateException().isThrownBy(() -> sit(SITTING.asked(), 8, 0.20)).withMessageContaining("the next call could go over");
        assertThat(spent()).isLessThanOrEqualTo(0.20);
        ResultsFile file = file();
        int reached = SET.reached(file).questions().size();
        assertThat(reached).isBetween(1, 7);
        assertThat(table(file)).contains("these are " + reached + " of the 8 questions", "right wrong", "of " + reached + " silent",
                "- No verdict: fewer than three quarters").doesNotContain("Worth", "start with");

        sit(TWO, 8, 3);
        assertThat(table(file().only(TWO))).as("and it goes on with fewer").contains("exam: 8 questions").doesNotContain("in parts");
        assertThat(table(file())).contains("these are " + SET.reached(file()).questions().size() + " of the 8 questions");
        assertThat(Sheets.items(Sheets.Sheet.SOURCES, SET, file())).as("the readers get all of this module's sources")
                .isEqualTo(Sheets.items(Sheets.Sheet.SOURCES, SET, file().only(List.of(Who.MODULE))));
    }

    @Test
    void beforeAnybodyHasAnsweredThereIsNoTable() throws IOException {
        assertThat(table(file())).isEqualTo("exam: claude-sonnet-5-6: no question has an answer from everybody yet.");
    }

    @Test
    void onlyThisModelIsAskedInParts() throws IOException {
        assertThat(SITTING.only(null)).isEqualTo(SITTING.asked());
        assertThat(TWO).containsExactly(Who.ONE_PROMPT, Who.MODULE);
        for (String wrong : List.of("ONE_PROMPT", "MODULE,PLAIN_AGENT", "MODULE,AGENT_ALONE", "", "module")) {
            assertThatIllegalArgumentException().as(wrong).isThrownBy(() -> SITTING.only(wrong));
        }
        Sitting haiku = Sitting.of("claude-haiku-5-5");
        assertThat(haiku.only(null)).isEqualTo(haiku.asked());
        assertThatIllegalArgumentException().isThrownBy(() -> haiku.only("MODULE,ONE_PROMPT"));

        ResultsFile gap = ResultsFile.open(folder.resolve("haiku.jsonl"), new Setup("exam", "s", "webs", "claude-haiku-5-5", "s", "abc", "d"));
        assertThatIllegalStateException().as("there a gap is a mistake").isThrownBy(() -> ExamTable.print(SET, gap, folder));
    }

    // ── What failed calls cost ───────────────────────────────────────

    /** 529 is what Claude says while it is busy, also with reading our forms: it passes, and it isn't the question. */
    @ParameterizedTest
    @ValueSource(ints = {429, 529})
    void aBusyClaudeCostsTwoTriesAndStopsIt(int status) {
        claude.instead = body -> StubClaude.purpose(body).equals("one prompt") ? StubClaude.error(status, "overloaded_error") : null;
        assertThatIllegalStateException().isThrownBy(() -> sit(TWO, 1, 3)).withMessageContaining("returned " + status)
                .withMessageContaining("nothing of it is saved");
        assertThat(claude.received).hasSize(2);
    }

    @Test
    void theOthersKeepTheirRetries() {
        Retry live = new Retry(4, Duration.ofSeconds(5), Duration.ofSeconds(25));
        assertThat(settings(live).retry()).isEqualTo(new Retry(2, Duration.ofSeconds(25), Duration.ofSeconds(25)));
        AgentProperties agent = Probe.agent(400, 1);
        assertThat(Sitting.of("claude-haiku-5-5").settings(agent)).isEqualTo(agent);
    }

    @Test
    void anExamAtTheShadowPriceDoesNotBegin() {
        AgentProperties right = settings(new Retry(1, Duration.ZERO, Duration.ZERO));
        AgentProperties asInTheApp = new AgentProperties(new AgentProperties.ModelSettings("anthropic", "q", 8_192, 32_768, Probe.PRICE),
                right.ollama(), right.anthropic(), 1, 400, Duration.ZERO, Duration.ZERO, right.retry());
        assertThatIllegalArgumentException().isThrownBy(() -> new Exam(window -> null, asInTheApp, null, TWO));
    }

    // ── An agent that is cut off while it thinks ─────────────────────

    /** It had opened a page, so its turn without a word looked like "I have read enough". */
    @Test
    void anAgentCutOffInItsThinkingIsStoppedByUsAlsoAfterAPage() throws IOException {
        claude.instead = body -> {
            int turn = body.path("messages").size();
            if (!StubClaude.purpose(body).equals("agent") || turn < 3) {
                return null;
            } else if (turn > 3) {
                return StubClaude.cutOffWhileThinking(6_500);
            }
            ArrayNode content = Recorded.JSON.createArrayNode();
            content.addObject().put("type", "tool_use").put("id", "toolu_page").put("name", "open_page").putObject("input").put("page", "S1");
            return StubClaude.reply(content, "tool_use", 40, 0);
        };
        Result agent = sit(SITTING.asked(), 1, 3).get("S2/0", Who.CAREFUL_AGENT);
        assertThat(agent.opened()).hasSize(1);
        assertThat(agent.stop()).isEqualTo(new Stop(By.OUR_LIMIT, "a reply was cut off"));
    }
}
