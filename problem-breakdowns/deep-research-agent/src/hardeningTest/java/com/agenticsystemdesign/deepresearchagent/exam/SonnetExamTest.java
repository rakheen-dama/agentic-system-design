package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.exam.Result.By;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Call;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Stop;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.exam.Sheets.Sheet;
import com.agenticsystemdesign.deepresearchagent.gateway.AgentProperties;
import com.agenticsystemdesign.deepresearchagent.gateway.AnthropicModel;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.deepresearchagent.gateway.Price;
import com.agenticsystemdesign.deepresearchagent.gateway.Retry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The exam on Claude Sonnet 5.6, whole, against a stub that thinks: three versions, a ledger and a cap of its own. */
class SonnetExamTest {

    private static final String SONNET = "claude-sonnet-5-6";
    private static final String KEY = "FAKE-key-for-a-test";
    private static final Sitting SITTING = Sitting.of(SONNET);
    private static final Price PRICE = new Price(2.00, 10.00, 0.10);
    private static final ExamSet SET = new ExamSet("filmed", List.of(StreetLightsKey.question("M1", 0), StreetLightsKey.question("C3", 0)),
            List.of(StreetLightsKey.decision(0)), List.of());

    @TempDir private Path folder;
    private StubClaude claude;

    @BeforeEach
    void start() throws IOException {
        claude = new StubClaude();
    }

    /** Whatever happened in a test, neither the key nor a word of Claude's errors was written down. */
    @AfterEach
    void stop() throws IOException {
        claude.close();
        try (Stream<Path> files = Files.walk(folder)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                assertThat(Files.readString(file)).as(file.toString()).doesNotContain(KEY, StubClaude.ITS_OWN_WORDS);
            }
        }
    }

    /** As the app would have it, with this stub for Claude. */
    private AgentProperties settings() {
        Retry retry = new Retry(2, Duration.ZERO, Duration.ZERO);
        return SITTING.settings(new AgentProperties(new AgentProperties.ModelSettings("anthropic", "qwen3.5:4b", 8_192, 32_768, Probe.PRICE),
                new AgentProperties.Ollama("x"), new AgentProperties.Anthropic(KEY, claude.url(), SONNET), 0.05, 400, Duration.ZERO,
                Duration.ofSeconds(10), retry));
    }

    private ResultsFile sit(Path place, double capUsd) throws IOException {
        AgentProperties agent = settings();
        AnthropicModel model = new AnthropicModel(KEY, claude.url(), SONNET, Duration.ofSeconds(10), Recorded.JSON);
        ResultsFile file = ResultsFile.open(place.resolve("exam.jsonl"), new Setup("filmed", "s", "webs", SONNET, agent.toString(), "abc", "d"));
        try (Ledger ledger = Ledger.open(place.resolve("ledger.txt"), capUsd)) {
            new Exam(window -> model, agent, ledger, SITTING.asked()).sit(SET.questions(), SET.decisions(), file);
        } catch (IllegalStateException e) {
            assertThat(e.getMessage()).doesNotContain(KEY, StubClaude.ITS_OWN_WORDS);
            throw e;
        }
        return file;
    }

    private ResultsFile sit() throws IOException {
        return sit(folder, SITTING.capUsd());
    }

    private static double spent(Path place) throws IOException {
        try (Ledger ledger = Ledger.open(place.resolve("ledger.txt"), 99)) {
            return ledger.spentUsd();
        }
    }

    // ── Who is asked, and what it may cost ───────────────────────────

    @Test
    void sonnetHasALedgerACapAndResultsOfItsOwnAndTheOthersKeepTheirs() {
        assertThat(SITTING.asked()).containsExactly(Who.CAREFUL_AGENT, Who.ONE_PROMPT, Who.MODULE);
        assertThat(SITTING.capUsd()).isEqualTo(3.00);
        assertThat(SITTING.ledger("billed")).hasToString("exam/ledger/billed-claude-sonnet-5-6.jsonl");
        assertThat(SITTING.results("exam")).hasToString("build/exam/exam-claude-sonnet-5-6");
        assertThat(SITTING.bothCounts()).isTrue();
        assertThat(settings().price()).isEqualTo(PRICE);
        assertThat(settings().model().price()).as("which the exam pays with, and the results file notes").isEqualTo(PRICE);
        assertThat(settings().budgetUsd()).isEqualTo(1.00);

        for (String other : List.of("claude-haiku-5-5", "qwen3.5:4b (abc) on Ollama 0.40.26")) {
            Sitting sitting = Sitting.of(other);
            assertThat(sitting.asked()).as(other).containsExactly(Who.PLAIN_AGENT, Who.CAREFUL_AGENT, Who.ONE_PROMPT, Who.MODULE,
                    Who.AGENT_ALONE, Who.PROPOSER);
            assertThat(sitting.capUsd()).isEqualTo(0.40);
            assertThat(sitting.ledger("billed")).hasToString("exam/ledger/billed.jsonl");
            assertThat(sitting.results("exam")).hasToString("build/exam/exam");
            assertThat(sitting.bothCounts()).isFalse();
            AgentProperties agent = Probe.agent(400, 1);
            assertThat(sitting.settings(agent)).isEqualTo(agent);
        }
    }

    @Test
    void onlyThreeVersionsAreAskedAndTheTableSaysSo() throws IOException {
        ResultsFile file = sit();
        assertThat(file.results()).extracting(one -> one.of() + " " + one.who()).containsExactly("M1/0 CAREFUL_AGENT", "M1/0 ONE_PROMPT",
                "M1/0 MODULE", "C3/0 ONE_PROMPT", "C3/0 MODULE", "C3/0 CAREFUL_AGENT");
        assertThat(file.results()).as("no turn came back changed").allMatch(one -> one.stop() == null && one.earlier().isEmpty());
        assertThat(claude.received).filteredOn(body -> body.contains("\"signature\"")).as("and turns did come back").isNotEmpty();

        List<String> lines = ExamTable.print(SET, file, folder);
        assertThat(lines).contains("%-27s   not asked on this model".formatted("One agent, plain"),
                "  %-27s  not asked on this model".formatted("One agent, plain"), "not asked on this model.").noneMatch(line -> line.contains("NaN"));
        assertThat(lines).filteredOn(line -> line.contains("PLAIN") || line.contains("plain $")).isEmpty();
        int thought = file.results().stream().flatMap(one -> one.calls().stream()).mapToInt(Call::thinking).sum();
        assertThat(thought).isPositive().isEqualTo(150 * (claude.received.size() - claude.received.size() / 3));
        assertThat(String.join(" ", lines)).contains("Of all the tokens written, " + thought + " were thinking.");
        for (Sheet sheet : List.of(Sheet.REPORTS, Sheet.PROPOSALS)) {
            assertThat(Sheets.items(sheet, SET, file)).as("nothing for the readers").isEmpty();
        }
    }

    @Test
    void theExamPaysForThinkingAndReservesItsRoom() throws IOException {
        double[] most = {0};
        claude.instead = body -> {
            try { // the call that is out counts what it can cost at most
                List<String> lines = Files.readAllLines(folder.resolve("ledger.txt"));
                double reserved = Recorded.JSON.readTree(lines.getLast()).path("usd").asDouble();
                assertThat(reserved).isGreaterThan(body.path("max_tokens").asInt() * 10.00 / 1e6);
                assertThat(body.path("max_tokens").asInt()).isGreaterThan(6_000);
                most[0] = Math.max(most[0], reserved);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return null;
        };
        ResultsFile file = sit();
        assertThat(most[0]).isPositive();
        double counted = file.results().stream().flatMap(one -> one.calls().stream()).mapToDouble(call -> (call.tokensRead() * 2.00
                + call.tokensWritten() * 10.00) / 1e6).sum();
        assertThat(spent(folder)).isCloseTo(counted, within(1e-9));
        assertThat(file.results().getFirst().calls()).anyMatch(call -> call.thinking() == 150 && call.tokensWritten() == 190);
    }

    /** The saved results of the other two models have no such count. */
    @Test
    void aCallFromBeforeThereWasThinkingHasNone() {
        Call old = Recorded.JSON.readValue("""
                {"what": "what", "reply": "{}", "finish": "STOP", "error": null, "tokensRead": 900, "cached": 0, "tokensWritten": 40,
                 "ms": 700, "usd": 0.0001}""", Call.class);
        assertThat(old).isEqualTo(new Call("what", "{}", FinishReason.STOP, null, 900, 0, 40, 700, 0.0001));
        assertThat(old.thinking()).isZero();
    }

    // ── What goes wrong ──────────────────────────────────────────────

    /** Our limit, as for a reply that is cut off: it counts for nobody and against nobody. */
    @Test
    void aReplyThatEndsInTheMiddleOfThinkingIsStoppedByUs() throws IOException {
        AtomicInteger left = new AtomicInteger(1);
        claude.instead = body -> StubClaude.purpose(body).equals("one prompt") && left.getAndDecrement() > 0
                ? StubClaude.cutOffWhileThinking(7_500) : null;
        ResultsFile file = sit();
        Result cut = file.get("M1/0", Who.ONE_PROMPT);
        assertThat(cut.says() + cut.codeSays().says()).isEqualTo("STOPPEDSTOPPED");
        assertThat(cut.calls()).singleElement().satisfies(call -> assertThat(call.thinking()).isEqualTo(7_500));
        assertThat(ExamTable.print(SET, file, folder)).anyMatch(line -> line.startsWith("M1/0 ONE_PROMPT: STOPPED_BY_US"));
        assertThat(file.get("C3/0", Who.ONE_PROMPT).says()).isEqualTo("NO");
    }

    @Test
    void tooManyCallsAtOnceStopItAndTheNextStartCarriesOn() throws IOException {
        claude.instead = body -> StubClaude.purpose(body).equals("what") ? StubClaude.error(429, "rate_limit_error") : null;
        assertThatIllegalStateException().isThrownBy(this::sit)
                .withMessageContaining("M1/0 MODULE has no answer (Claude returned 429 RATE_LIMIT_ERROR): nothing of it is saved");
        claude.instead = body -> null;
        ResultsFile file = sit();
        assertThat(file.results()).hasSize(6).allMatch(one -> one.stop() == null);
    }

    /** One question that Claude refuses is no answer of it, and a request that it refuses altogether stops the exam at once. */
    @Test
    void aRefusedRequestIsNoAnswerAndIfOneWordIsRefusedTooNothingGoesOn() throws IOException {
        claude.instead = body -> StubClaude.purpose(body).equals("answer") ? StubClaude.error(400, "invalid_request_error") : null;
        ResultsFile file = sit();
        assertThat(file.get("M1/0", Who.CAREFUL_AGENT).stop()).isEqualTo(new Stop(By.MODEL, "Claude returned 400 INVALID_REQUEST_ERROR"));
        assertThat(file.get("M1/0", Who.MODULE).stop()).isNull();

        claude.instead = body -> StubClaude.error(400, "invalid_request_error");
        int before = claude.received.size();
        assertThatIllegalStateException().isThrownBy(() -> sit(Files.createDirectories(folder.resolve("all")), 3))
                .withMessageContaining("one word gets none either");
        assertThat(claude.received).hasSize(before + 2);
    }

    @Test
    void theCapHoldsWithTheRoomForThinkingInIt() throws IOException {
        for (double cap : new double[] {0.08, 0.10}) {
            Path place = Files.createDirectories(folder.resolve("cap" + cap));
            assertThatIllegalStateException().isThrownBy(() -> sit(place, cap)).withMessageContaining("the next call could go over");
            assertThat(spent(place)).isPositive().isLessThanOrEqualTo(cap);
            int sent = claude.received.size();
            assertThatIllegalStateException().as("and a new start changes nothing").isThrownBy(() -> sit(place, cap * 0.6));
            assertThat(claude.received).hasSize(sent);
        }
    }

    /** {@code kill -9} while a call is out: what stands on the disk then is what the next start finds. */
    @Test
    void stoppedAtAnyCallItCarriesOnAndForgetsNoMoney() throws IOException {
        Map<Integer, Path> places = new HashMap<>();
        claude.instead = body -> {
            int call = claude.received.size();
            if (call % 4 == 1) {
                places.put(call, copyOf(folder, folder.resolveSibling(folder.getFileName() + "-" + call)));
            }
            return null;
        };
        List<String> whole = sit().results().stream().map(SonnetExamTest::what).toList();
        claude.instead = body -> null;
        assertThat(places).hasSizeGreaterThanOrEqualTo(5);
        for (Path place : places.values()) {
            double before = spent(place);
            assertThat(before).as("the call that was out counts in full").isGreaterThan(0.06);
            assertThat(sit(place, 3).results()).as(place.toString()).extracting(SonnetExamTest::what).isEqualTo(whole);
            assertThat(spent(place)).isGreaterThan(before);
        }
    }

    private static String what(Result one) {
        return one.of() + one.who() + one.stop() + one.says() + one.sources() + one.codeSays() + one.places() + one.searches();
    }

    private static Path copyOf(Path from, Path to) {
        try {
            Files.createDirectories(to);
            for (String file : List.of("exam.jsonl", "ledger.txt")) {
                Files.copy(from.resolve(file), to.resolve(file));
            }
            return to;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
