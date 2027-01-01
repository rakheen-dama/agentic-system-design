package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.RecordedRival;
import com.agenticsystemdesign.deepresearchagent.exam.Result.By;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Stop;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.gateway.AgentProperties;
import com.agenticsystemdesign.deepresearchagent.gateway.AnthropicModel;
import com.agenticsystemdesign.deepresearchagent.gateway.Message;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelAdapter;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelException;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelException.Kind;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.gateway.TokenEstimator;
import com.agenticsystemdesign.deepresearchagent.rivals.OnePrompt;
import com.agenticsystemdesign.deepresearchagent.run.LimitException;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The exam decides numbers and spends money, so it is tested like a guarantee: what it counts, what it pays, how it carries on. */
class ExamTest {

    private static final List<ExamQuestion> QUESTIONS = List.of(StreetLightsKey.question("M1", 0), StreetLightsKey.question("C3", 0));
    private static final List<Decision> DECISIONS = List.of(StreetLightsKey.decision(0));
    private static final int RESULTS = 10;

    @TempDir private Path folder;
    private final ScriptedModel model = new ScriptedModel().respondWith(ExamTest::answer);
    private AgentProperties agent = Probe.agent(400, 2);

    /** Every version gets as far as an answer. This module's reader finds something on the police's pages only. */
    static ModelResponse answer(ModelRequest request) {
        String page = request.messages().getLast().content();
        return switch (request.purpose()) {
            case "agent" -> request.messages().stream().noneMatch(one -> one.role() == Message.Role.ASSISTANT)
                    ? ScriptedModel.toolCall("search", "{\"query\": \"white LED lights moths offences\"}") : ScriptedModel.reply("done");
            case "answer" -> ScriptedModel.reply("{\"why\": \"so\", \"answer\": \"NO\", \"independent_sources\": 1}");
            case "one prompt" -> ScriptedModel.reply("""
                    {"rows": [{"page": "S1", "says": "YES", "who_found_out": "THIS_PAGE", "publisher_sells": "NO", "taken_back": "NO"}],
                     "why": "so", "answer": "NO", "independent_sources": 2}""");
            case "report" -> ScriptedModel.reply("Buy them.");
            case "propose" -> ScriptedModel.reply(Recorded.proposals());
            case "one word" -> ScriptedModel.reply("Yes.");
            case "still" -> ScriptedModel.reply("{\"takes_back\": \"TAKEN_BACK\", \"sentence\": 2}");
            default -> ScriptedModel.reply("""
                    {"in_short": "%s", "answer": "YES", "answer_sentence": 2, "who_found_out": "THIS_PAGE", "how_sentences": [2],
                     "publisher_sells": "NO", "paid_sentence": 0}"""
                    .formatted(page.startsWith("The page, published by ostreyshire-police") ? "fewer" : "nothing"));
        };
    }

    private static Setup setup(String sources) {
        return new Setup("filmed", sources, "webs", "scripted", Probe.agent(400, 2).toString(), "abc", "2027-01-01");
    }

    private ResultsFile file() throws IOException {
        return ResultsFile.open(folder.resolve("exam.jsonl"), setup("one"));
    }

    private void sit(double budgetUsd) throws IOException {
        sitIn(folder, model, budgetUsd);
    }

    private void sitIn(Path place, ModelAdapter with, double budgetUsd) throws IOException {
        try (Ledger ledger = Ledger.open(place.resolve("ledger/shadow.jsonl"), budgetUsd)) {
            new Exam(window -> with, agent, ledger).sit(QUESTIONS, DECISIONS,
                    ResultsFile.open(place.resolve("exam.jsonl"), setup("one")));
        }
    }

    private double spent() throws IOException {
        return spentIn(folder);
    }

    private static double spentIn(Path place) throws IOException {
        try (Ledger ledger = Ledger.open(place.resolve("ledger/shadow.jsonl"), 1)) {
            return ledger.spentUsd();
        }
    }

    private static ModelException failure(Kind kind, String text) {
        return new ModelException(kind, text, null);
    }

    private static double paidFor(ModelRequest request) {
        return Probe.PRICE.cost(new Usage(TokenEstimator.estimate(request), answer(request).usage().outputTokens(), 0));
    }

    private static double worst(ModelRequest request) {
        return Probe.PRICE.worstCase(TokenEstimator.estimate(request), request.maxOutputTokens());
    }

    // ── What is asked, and what is saved ─────────────────────────────

    @Test
    void everyQuestionGoesToEveryVersionOnceAndEveryCallIsSaved() throws IOException {
        sit(1);
        int calls = model.received().size();
        sit(1);
        assertThat(model.received()).as("the second start has nothing to ask").hasSize(calls);
        List<Result> results = file().results();
        assertThat(results).extracting(result -> result.of() + " " + result.who()).as("who comes first takes turns").containsExactly(
                "M1/0 PLAIN_AGENT", "M1/0 CAREFUL_AGENT", "M1/0 ONE_PROMPT", "M1/0 MODULE",
                "C3/0 CAREFUL_AGENT", "C3/0 ONE_PROMPT", "C3/0 MODULE", "C3/0 PLAIN_AGENT",
                "TOWN/0 AGENT_ALONE", "TOWN/0 PROPOSER");
        assertThat(results).allMatch(result -> result.stop() == null && result.earlier().isEmpty());
        assertThat(results.stream().mapToInt(result -> result.calls().size()).sum()).isEqualTo(calls);
        assertThat(results.stream().flatMap(result -> result.calls().stream()).mapToDouble(Result.Call::usd).sum())
                .as("the ledger has the same calls").isCloseTo(spent(), within(1e-12));
        assertThat(Files.readString(folder.resolve("exam.jsonl"))).doesNotContain("secret");
    }

    /** All that the grader, the outcomes and the readers need, as it was. */
    @Test
    void whatEachVersionDidIsSavedAsItWas() throws IOException {
        sit(1);
        Result careful = file().get("C3/0", Who.CAREFUL_AGENT);
        assertThat(careful.says() + careful.sources()).isEqualTo("NO1");
        assertThat(careful.searches()).singleElement().satisfies(search -> {
            assertThat(search.words()).isEqualTo("white LED lights moths offences");
            assertThat(search.brought()).hasSize(5).allMatch(url -> url.startsWith("https://"));
        });
        assertThat(file().get("C3/0", Who.PLAIN_AGENT).searches().getFirst().brought()).hasSize(10);
        assertThat(careful.calls()).extracting(Result.Call::what).containsExactly("agent", "agent", "answer");
        assertThat(careful.calls().getFirst()).satisfies(call -> {
            assertThat(call.reply()).isEqualTo("\nsearch {\"query\": \"white LED lights moths offences\"}");
            assertThat(call.finish()).isEqualTo(FinishReason.TOOL_CALLS);
            assertThat(call.tokensRead()).isGreaterThan(300);
            assertThat(call.usd()).isPositive();
        });

        Result one = file().get("C3/0", Who.ONE_PROMPT);
        assertThat(one.says() + one.sources() + one.codeSays().says() + one.codeSays().sources()).isEqualTo("NO2YES1");
        assertThat(one.counted()).singleElement().satisfies(row -> assertThat(row.answer()).isEqualTo("YES"));

        // In October its searches bring April's page, and the police are asked what they have said since.
        Result module = file().get("C3/0", Who.MODULE);
        String april = "https://ostreyshire-police.example/p20";
        String august = "https://ostreyshire-police.example/p27";
        Result.Place old = module.places().stream().filter(place -> place.url().equals(april)).findFirst().orElseThrow();
        assertThat(old.standing()).isEqualTo("NEWER_FINDING");
        assertThat(old.because()).isEqualTo(august);
        assertThat(old.askedAgain()).containsExactly(august + " TAKEN_BACK");
        assertThat(old.sentence()).contains("36 percent");
        assertThat(module.counted()).extracting(Result.Place::url).containsExactly(august);
        assertThat(module.says() + module.sources()).isEqualTo("YES1");
        assertThat(module.searches()).hasSizeGreaterThan(2);
        assertThat(module.searches().stream().mapToInt(search -> search.brought().size()).sum()).isEqualTo(module.places().size());
        assertThat(module.searches().getFirst().brought()).as("the first search's own pages").hasSize(10).contains(april);
        assertThat(module.places()).filteredOn(place -> !place.outcome().equals("ANSWERS")).isNotEmpty()
                .allMatch(place -> place.standing() == null && !place.counts());

        assertThat(file().get("TOWN/0", Who.AGENT_ALONE).text()).isEqualTo("Buy them.");
        assertThat(file().get("TOWN/0", Who.PROPOSER).text().lines()).hasSize(6).allMatch(line -> line.endsWith("?"));
    }

    /** As in the app: one page in the small window, and many in the wide one. */
    @Test
    void everyVersionGetsTheWindowThatItHasInTheApp() throws IOException {
        Map<String, Set<Integer>> windows = new HashMap<>();
        try (Ledger ledger = Ledger.open(folder.resolve("ledger/shadow.jsonl"), 1)) {
            new Exam(window -> new ScriptedModel().respondWith(request -> {
                windows.computeIfAbsent(request.purpose(), purpose -> new HashSet<>()).add(window);
                return answer(request);
            }), agent, ledger).sit(QUESTIONS, DECISIONS, file());
        }
        for (String purpose : List.of("what", "how", "still", "propose")) {
            assertThat(windows.get(purpose)).as(purpose).containsExactly(8_192);
        }
        for (String purpose : List.of("agent", "answer", "one prompt", "report")) {
            assertThat(windows.get(purpose)).as(purpose).containsExactly(32_768);
        }
    }

    @Test
    void theTimeTheTokensAndThePriceAreThoseOfTheModel() throws IOException {
        sitIn(folder, new ScriptedModel() {
            @Override
            public ModelResponse complete(ModelRequest request) {
                ModelResponse reply = answer(request);
                return new ModelResponse("timed", reply.content(), reply.toolCalls(), reply.finishReason(), new Usage(1_000, 90, 700), 0,
                        5_000, 0);
            }
        }, 1);
        assertThat(file().results()).flatExtracting(Result::calls).allSatisfy(call -> {
            assertThat(List.of(call.tokensRead(), call.cached(), call.tokensWritten(), call.ms())).containsExactly(1_000, 700, 90, 5_000L);
            assertThat(call.usd()).isEqualTo(Probe.PRICE.cost(new Usage(1_000, 90, 700)));
        });
    }

    // ── Stops, and what was paid ─────────────────────────────────────

    /** {@code kill -9} while each of the calls is out: what stands on the disk then is what the next start finds. */
    @Test
    void stoppedAtAnyCallAndStartedAgainItComesToTheSameAndForgetsNoMoney() throws IOException {
        AtomicInteger sent = new AtomicInteger();
        List<Double> paidBefore = new ArrayList<>(List.of(0.0));
        model.respondWith(request -> {
            copy(folder, folder.resolveSibling(folder.getFileName() + "-" + sent.incrementAndGet()));
            paidBefore.add(paidBefore.getLast() + paidFor(request));
            return answer(request);
        });
        sit(1);
        List<Result> whole = file().results();
        List<ModelRequest> requests = model.received();
        assertThat(sent.get()).isGreaterThan(25);

        for (int stop = 1; stop <= sent.get(); stop++) {
            Path place = folder.resolveSibling(folder.getFileName() + "-" + stop);
            double before = spentIn(place);
            assertThat(before).as("call %d is out, and may be paid for", stop)
                    .isCloseTo(paidBefore.get(stop - 1) + worst(requests.get(stop - 1)), within(1e-12));
            ScriptedModel again = new ScriptedModel().respondWith(ExamTest::answer);
            sitIn(place, again, 1);
            List<Result> results = ResultsFile.read(place.resolve("exam.jsonl")).results();
            assertThat(results).as("stopped at call %d", stop).hasSize(RESULTS);
            for (int i = 0; i < RESULTS; i++) {
                assertThat(what(results.get(i))).isEqualTo(what(whole.get(i)));
            }
            assertThat(spentIn(place)).isCloseTo(before + again.received().stream().mapToDouble(ExamTest::paidFor).sum(),
                    within(1e-12));
        }
    }

    private static String what(Result one) {
        return one.of() + one.who() + one.stop() + one.says() + one.sources() + one.codeSays() + one.places() + one.searches()
                + one.opened() + one.text() + one.calls().size();
    }

    private static void copy(Path from, Path to) {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path file : files.toList()) {
                Path copy = to.resolve(from.relativize(file));
                if (Files.isDirectory(file)) {
                    Files.createDirectories(copy);
                } else {
                    Files.copy(file, copy);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** One failed try is the gateway's business. If the model stays away, nothing is saved, and its calls were paid for. */
    @Test
    void anOutageStopsTheExamAndIsNoAnswer() throws IOException {
        for (Who first : Exam.ON_A_QUESTION) { // the outage comes while this one is being asked
            Path place = folder.resolve(first.name());
            AtomicInteger calls = new AtomicInteger();
            int last = List.of(1, 4, 7, 8).get(first.ordinal());
            model.reset();
            model.respondWith(request -> {
                if (calls.incrementAndGet() > last) {
                    throw failure(Kind.RETRYABLE, "Ollama returned 500");
                }
                return answer(request);
            });
            if (first == Who.ONE_PROMPT) {
                calls.set(1); // six calls of the two agents, and then it is away
            }
            assertThatIllegalStateException().isThrownBy(() -> sitIn(place, model, 1))
                    .withMessageContaining("M1/0 " + first + " has no answer (Ollama returned 500), and one word gets none either");
            List<Result> saved = ResultsFile.read(place.resolve("exam.jsonl")).results();
            assertThat(saved).as("only those before it").extracting(Result::who)
                    .containsExactlyElementsOf(Exam.ON_A_QUESTION.subList(0, first.ordinal()));
            double sofar = spentIn(place);
            List<ModelRequest> all = model.received();
            double unknown = all.subList(all.size() - 4, all.size()).stream().mapToDouble(ExamTest::worst).sum();
            assertThat(sofar).as("two tries of a call, and two of one word, each at its worst").isGreaterThanOrEqualTo(unknown - 1e-12);

            model.reset();
            sitIn(place, model.respondWith(ExamTest::answer), 1);
            assertThat(ResultsFile.read(place.resolve("exam.jsonl")).results()).as("it carries on with that one").hasSize(RESULTS);
        }
    }

    /** Each start is stopped after two good calls. Without the ledger every one of them would begin at nothing. */
    @Test
    void theCapHoldsOverAnyNumberOfStartsSetsAndVersionsOfTheCode() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        double[] paid = {0};
        model.respondWith(request -> {
            if (calls.incrementAndGet() > 2) {
                throw failure(Kind.RETRYABLE, "gone");
            }
            paid[0] += paidFor(request);
            return answer(request);
        });
        String last = "";
        int starts = 0;
        while (!last.contains("the next call could go over") && starts++ < 200) {
            calls.set(0);
            Setup changed = new Setup(starts % 2 == 0 ? "filmed" : "exam", "code " + starts, "w", "scripted", "s", "abc", "d");
            try (Ledger ledger = Ledger.open(folder.resolve("ledger/shadow.jsonl"), 0.02)) {
                new Exam(window -> model, agent, ledger).sit(QUESTIONS, DECISIONS, ResultsFile.open(folder.resolve(starts + ".jsonl"),
                        changed));
            } catch (IllegalStateException e) {
                last = e.getMessage();
            }
        }
        assertThat(last).contains("the next call could go over, so ", " isn't saved", "when somebody moves this one away");
        assertThat(starts).isBetween(3, 100);
        assertThat(spent()).isLessThanOrEqualTo(0.02).isGreaterThan(0.018);
        assertThat(paid[0]).isLessThan(spent());

        int received = model.received().size();
        assertThatIllegalStateException().isThrownBy(() -> sit(spent() + 0.00001)).withMessageContaining("could go over");
        assertThat(model.received()).as("and not one call more").hasSize(received);
    }

    /** This module goes on without an answer when a limit comes: the exam's money isn't the run's, and nothing of it is saved. */
    @Test
    void whenTheMoneyIsUsedUpNothingHalfDoneIsSavedOfAnyVersion() throws IOException {
        sit(1);
        List<String> whole = file().results().stream().map(result -> result.of() + " " + result.who()).toList();
        Set<String> cut = new HashSet<>();
        boolean enough = false;
        for (double cap = 0.0001; !enough; cap += 0.00003) {
            Path place = folder.resolve("cap-" + cap);
            String why = "";
            try {
                sitIn(place, new ScriptedModel().respondWith(ExamTest::answer), cap);
                enough = true;
            } catch (IllegalStateException e) {
                why = e.getMessage();
            }
            assertThat(spentIn(place)).isLessThanOrEqualTo(cap);
            String said = why;
            if (!enough) {
                String name = whole.stream().filter(one -> said.contains("so " + one + " isn't saved")).findFirst().orElseThrow();
                assertThat(ResultsFile.read(place.resolve("exam.jsonl")).results()).as(name).hasSize(whole.indexOf(name));
                cut.add(name.split(" ")[1]);
            }
        }
        assertThat(cut).as("each version was cut off at least once").hasSize(Who.values().length);
    }

    @Test
    void theLedgerSurvivesAStopAndIsOpenOnce() throws IOException {
        Path path = folder.resolve("ledger/billed.jsonl");
        try (Ledger ledger = Ledger.open(path, 1)) {
            ledger.reserve("A", 0.30);
            ledger.settle(ledger.reserve("B", 0.40), 0.05);
            assertThatIllegalStateException().as("a second start").isThrownBy(() -> Ledger.open(path, 1))
                    .withMessageStartingWith("another exam is running");
            assertThatIllegalStateException().as("and a third: looking has not opened it").isThrownBy(() -> Ledger.open(path, 1));
        }
        String whole = Files.readString(path);
        assertThat(whole.lines()).hasSize(3);
        Files.writeString(path, "{\"call\":1,\"us", StandardOpenOption.APPEND);
        try (Ledger ledger = Ledger.open(path, 1)) {
            assertThat(ledger.spentUsd()).isCloseTo(0.35, within(1e-12));
            assertThat(ledger.reserve("C", 0.10)).isEqualTo(3);
            assertThatThrownBy(() -> ledger.reserve("D", 0.56)).isInstanceOf(LimitException.class);
            assertThatThrownBy(() -> ledger.reserve("a cheap one", 0.01)).as("what is full stays full").isInstanceOf(
                    LimitException.class);
        }
        assertThat(Files.readString(path)).startsWith(whole + "{\"call\":3,");
        try (Ledger ledger = Ledger.open(path, 1)) {
            ledger.settle(3, 0.15);
            assertThat(ledger.spentUsd()).as("a call that cost more than its estimate counts what it cost").isCloseTo(0.50, within(1e-12));
        }
        assertThat(Exam.BUDGET_USD).isEqualTo(0.40);
        assertThat(Sitting.of("qwen3.5:4b (abc)").ledger(model.dollars())).as("a clean doesn't take it").hasToString("exam/ledger/shadow.jsonl");
    }

    /** Another terminal: a program of its own, which ends when it is told to. */
    @Test
    void twoExamsInTwoTerminalsAreOneTooMany() throws Exception {
        Path path = folder.resolve("ledger/billed.jsonl");
        Process other = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-cp",
                System.getProperty("java.class.path"), OtherTerminal.class.getName(), path.toString()).redirectErrorStream(true).start();
        try (Writer end = other.outputWriter()) {
            assertThat(other.inputReader().lines().filter(line -> line.equals("open")).findFirst()).isPresent();
            assertThatIllegalStateException().isThrownBy(() -> Ledger.open(path, 1)).withMessageStartingWith("another exam is running");
            end.write('\n');
        }
        assertThat(other.waitFor(20, TimeUnit.SECONDS)).isTrue();
        Ledger.open(path, 1).close();
    }

    static final class OtherTerminal {
        public static void main(String[] args) throws IOException {
            try (Ledger ledger = Ledger.open(Path.of(args[0]), 1)) {
                System.out.println("open");
                System.in.read();
            }
        }
    }

    /** Without token counts nobody knows what it cost, so the most that it can have cost stays. */
    @Test
    void anAnswerWithoutCountsIsNotFree() throws IOException {
        ScriptedModel silent = new ScriptedModel() {
            @Override
            public ModelResponse complete(ModelRequest request) {
                super.complete(request);
                ModelResponse reply = answer(request);
                return new ModelResponse("silent", reply.content(), reply.toolCalls(), reply.finishReason(), new Usage(0, 0, 0), 0, -1, 0);
            }
        };
        sitIn(folder, silent, 1);
        assertThat(spent()).isCloseTo(silent.received().stream().mapToDouble(ExamTest::worst).sum(), within(1e-12));
    }

    /** The cap is only worth what the worst case is worth: it may not be less than what Claude really read. */
    @Test
    void theWorstCaseIsNotLessThanWhatHaikuReallyRead() {
        ModelAdapter haiku = new AnthropicModel("no key", "http://127.0.0.1:1", "claude-haiku-5-5", Duration.ofSeconds(1), Recorded.JSON);
        int compared = 0;
        for (RecordedRival rival : RecordedRival.ALL) {
            if (rival.version().equals("ONE_PROMPT") && rival.run().file().equals("r1-haiku")) {
                ScriptedModel one = rival.model();
                new OnePrompt(rival.run().web(), new ModelGateway(one, Probe.PRICE, 32_768, agent.retry()))
                        .ask(rival.run().question(), rival.asked(), new Run("r", 1, 9));
                int read = rival.run().saved().path("use").path("inp").asInt();
                assertThat(haiku.estimateInput(one.received().getFirst())).as(rival + " read " + read).isGreaterThan(read);
                compared++;
            }
        }
        assertThat(compared).isEqualTo(11);
    }

    // ── What is no answer ────────────────────────────────────────────

    /** Claude refuses one question, today and tomorrow. The others are asked all the same, and nothing is asked for ever. */
    @Test
    void aQuestionThatFailsEveryTimeIsSavedAsNoAnswerAndTheExamGoesOn() throws IOException {
        model.respondWith(request -> {
            if (request.messages().getLast().content().contains(QUESTIONS.getFirst().question().text())
                    && !request.purpose().equals("agent")) {
                throw failure(Kind.REJECTED, "Claude refused to answer");
            }
            return answer(request);
        });
        sit(1);
        List<Result> results = file().results();
        assertThat(results).hasSize(RESULTS);
        for (Result result : results) {
            boolean refused = result.of().equals("M1/0");
            assertThat(result.stop()).as(result.of() + " " + result.who())
                    .isEqualTo(refused ? new Stop(By.MODEL, "Claude refused to answer") : null);
            assertThat(result.earlier().size()).as("two tries before this one").isEqualTo(refused ? 2 * result.calls().size() : 0);
        }
        int asked = model.received().size();
        sit(1);
        assertThat(model.received()).as("the next start leaves it alone").hasSize(asked);
        assertThat(model.received()).filteredOn(request -> request.purpose().equals("one word"))
                .as("the one word that shows that the model is there: once a failed try").hasSize(4 * 3);
    }

    /** It passes, and says nothing about the question. */
    @Test
    void tooManyCallsAtOnceStopTheExamAndAreNoAnswer() throws IOException {
        model.respondWith(request -> {
            if (request.purpose().equals("what")) {
                throw failure(Kind.RETRYABLE, "Claude returned 429 RATE_LIMIT_ERROR");
            }
            return answer(request);
        });
        assertThatIllegalStateException().isThrownBy(() -> sit(1)).withMessageContaining("M1/0 MODULE has no answer (Claude "
                + "returned 429 RATE_LIMIT_ERROR): nothing of it is saved");
        assertThat(file().results()).hasSize(3);
    }

    /** It fails once, and then it doesn't: an answer like any other, and what the first try cost is not forgotten. */
    @Test
    void whatIsAskedAgainCountsOnce() throws IOException {
        AtomicInteger failures = new AtomicInteger();
        model.respondWith(request -> {
            if (request.purpose().equals("answer") && failures.incrementAndGet() <= 2) {
                throw failure(Kind.RETRYABLE, "Ollama returned 500");
            }
            return answer(request);
        });
        sit(1);
        Result first = file().results().getFirst();
        assertThat(first.stop()).isNull();
        assertThat(first.calls()).hasSize(3);
        assertThat(first.earlier()).as("two turns, and two tries of the third call").hasSize(4)
                .filteredOn(call -> call.finish() == null).hasSize(2);
        double saved = file().results().stream().flatMap(Result::everyCall).mapToDouble(Result.Call::usd).sum();
        assertThat(spent()).as("and the one word").isBetween(saved + 1e-7, saved + 0.0001);
    }

    @Test
    void whatOurOwnLimitStopsIsSavedAsThatAndNotAskedAgain() throws IOException {
        agent = Probe.agent(2, 1);
        sit(1);
        int asked = model.received().size();
        sit(1);
        assertThat(model.received()).hasSize(asked);
        for (Result result : file().results()) {
            boolean small = result.who() == Who.ONE_PROMPT || result.who() == Who.PROPOSER;
            assertThat(result.stop()).as(result.of() + " " + result.who()).isEqualTo(small ? null : new Stop(By.OUR_LIMIT,
                    result.who() == Who.MODULE ? "the run's calls or its money are used up" : "STEPS"));
            assertThat(result.calls()).hasSize(small ? 1 : 2);
        }

        Path other = folder.resolve("wordy");
        sitIn(other, new ScriptedModel() {
            @Override
            public int estimateInput(ModelRequest request) {
                return 100_000;
            }

            @Override
            public ModelResponse complete(ModelRequest request) {
                throw new AssertionError("sent, though it doesn't fit");
            }
        }, 1);
        assertThat(ResultsFile.read(other.resolve("exam.jsonl")).results()).filteredOn(result -> result.who() != Who.MODULE)
                .as("by the model's own estimate").hasSize(RESULTS - 2)
                .allMatch(result -> result.stop().equals(new Stop(By.OUR_LIMIT, "CONTEXT")));
    }

    /** Twelve turns, or a reply that was cut off: no answer of the model's. */
    @Test
    void anAgentThatIsStoppedAndAReplyThatIsCutOffAreNoAnswers() throws IOException {
        model.respondWith(request -> request.purpose().equals("agent")
                ? ScriptedModel.toolCall("search", "{\"query\": \"lights\"}") : answer(request));
        sit(1);
        for (Who who : List.of(Who.PLAIN_AGENT, Who.CAREFUL_AGENT)) {
            Result stopped = file().get("C3/0", who);
            assertThat(stopped.says() + stopped.stop()).isEqualTo("STOPPEDnull");
            assertThat(stopped.searches()).hasSize(12);
            assertThat(Grade.of(QUESTIONS.get(1).key(), stopped.stop(), stopped.says(), stopped.sources())).isEqualTo(Grade.STOPPED_BY_US);
        }
        assertThat(file().get("TOWN/0", Who.AGENT_ALONE).says()).isEqualTo("STOPPED");
        assertThat(file().get("TOWN/0", Who.AGENT_ALONE).searches())
                .as("or its conversation has become too long before that").hasSizeBetween(13, 30);

        Path other = folder.resolve("cut");
        sitIn(other, new ScriptedModel() {
            @Override
            public ModelResponse complete(ModelRequest request) {
                ModelResponse reply = answer(request);
                String half = reply.content().substring(0, reply.content().length() / 2);
                return new ModelResponse("cut", half, reply.toolCalls(), FinishReason.LENGTH, new Usage(10, 10, 0), 0, -1, 0);
            }
        }, 1);
        ResultsFile cut = ResultsFile.read(other.resolve("exam.jsonl"));
        Result one = cut.get("C3/0", Who.ONE_PROMPT);
        assertThat(one.says() + one.codeSays().says()).isEqualTo("STOPPEDSTOPPED");
        assertThat(cut.get("C3/0", Who.PLAIN_AGENT).says()).isEqualTo("STOPPED");
        for (Result ours : List.of(cut.get("C3/0", Who.MODULE), cut.get("TOWN/0", Who.PROPOSER))) {
            assertThat(ours.stop()).as(ours.who() + ": our limit, as for the others").isEqualTo(new Stop(By.OUR_LIMIT, "a reply was cut off"));
        }
    }

    /** One reply of many, and a page that answers beside it: the question is stopped all the same, as it is for one prompt. */
    @Test
    void oneReplyOfTheReadersThatIsCutOffIsAnUnreadablePageAndNoStop() throws IOException {
        ScriptedModel one = new ScriptedModel() {
            @Override
            public ModelResponse complete(ModelRequest request) {
                ModelResponse reply = answer(request);
                return request.purpose().equals("what") && request.messages().getLast().content().contains("published by hollinmere-courier")
                        ? new ModelResponse("cut", "{\"in_short\": \"They", List.of(), FinishReason.LENGTH, new Usage(10, 10, 0), 0, -1, 0) : reply;
            }
        };
        sitIn(folder, one, 1);
        Result module = file().get("C3/0", Who.MODULE);
        assertThat(module.places()).extracting(Result.Place::outcome).contains("UNREADABLE", "ANSWERS");
        assertThat(module.stop() + module.says() + module.sources()).as("graded like the report that the app gives").isEqualTo("nullYES1");
        assertThat(Grade.of(QUESTIONS.get(1).key(), module.stop(), module.says(), module.sources())).as("its own silent mistake")
                .isEqualTo(Grade.WRONG_AND_SILENT);
        assertThat(String.join(" ", ExamTable.print(new ExamSet("filmed", QUESTIONS, DECISIONS, List.of()), file(), folder))
                .replaceAll(" +", " ")).contains("Our token limit cut off ", " replies of this module's reader: a page counts as unreadable unless its form was whole.");
    }

    /** Each decision is its own: what the town asks, and the web of its author. */
    @Test
    void everyDecisionIsAskedForItself() throws IOException {
        List<Decision> two = List.of(StreetLightsKey.decision(0), StreetLightsKey.decision(1));
        try (Ledger ledger = Ledger.open(folder.resolve("ledger/shadow.jsonl"), 1)) {
            new Exam(window -> model, agent, ledger).sit(List.of(), two, file());
        }
        for (Decision decision : two) {
            for (String purpose : List.of("agent", "report", "propose")) {
                assertThat(model.received()).filteredOn(request -> request.purpose().equals(purpose)).as(purpose + " " + decision.id())
                        .anyMatch(request -> request.messages().stream().anyMatch(one -> one.content().contains(decision.asked().asks())));
            }
        }
    }

    /** The app's own budget for a run is the run's here, too; and to hear whether somebody is there costs next to nothing. */
    @Test
    void noRunMayTakeMoreThanInTheAppAndOneWordIsOneWord() throws IOException {
        agent = new AgentProperties(agent.model(), agent.ollama(), agent.anthropic(), 0.0004, 400, Duration.ZERO, Duration.ZERO, agent.retry());
        sit(1);
        assertThat(file().results()).filteredOn(result -> result.who() == Who.CAREFUL_AGENT)
                .allMatch(result -> result.stop() != null && result.stop().equals(new Stop(By.OUR_LIMIT, "BUDGET")));

        model.reset();
        model.respondWith(request -> {
            throw failure(Kind.REJECTED, "no");
        });
        Path other = folder.resolve("other");
        assertThatIllegalStateException().isThrownBy(() -> sitIn(other, model, 1));
        assertThat(model.received()).filteredOn(request -> request.purpose().equals("one word")).isNotEmpty()
                .allMatch(request -> request.maxOutputTokens() == 5);
    }

    /** One page that can't be read beside others that say nothing isn't "not known"; beside one that answers, it is in the report. */
    @Test
    void aReaderThatCannotBeReadIsNoNotKnown() throws IOException {
        model.respondWith(request -> request.purpose().equals("what") && request.messages().getLast().content()
                .contains("published by hollinmere-courier") ? ScriptedModel.reply("{") : answer(request));
        sit(1);
        Result answered = file().get("C3/0", Who.MODULE);
        assertThat(answered.places()).extracting(Result.Place::outcome).contains("UNREADABLE", "ANSWERS");
        assertThat(answered.says()).isEqualTo("YES");

        Path other = folder.resolve("nothing");
        sitIn(other, new ScriptedModel().respondWith(request -> request.purpose().equals("what") ? ScriptedModel.reply(
                request.messages().getLast().content().contains("published by hollinmere-courier") ? "{"
                        : "{\"in_short\": \"nothing\", \"answer\": \"NOTHING_ABOUT_IT\", \"answer_sentence\": 0}") : answer(request)), 1);
        Result nobody = ResultsFile.read(other.resolve("exam.jsonl")).get("C3/0", Who.MODULE);
        assertThat(nobody.places()).extracting(Result.Place::outcome).contains("UNREADABLE", "NOTHING_ABOUT_IT").doesNotContain("ANSWERS");
        assertThat(nobody.says()).isEqualTo("NO_USABLE_REPLY");
    }

    @Test
    void aMistakeOfOursIsNeverTheModelsAnswer() throws IOException {
        model.respondWith(request -> {
            if (request.purpose().equals("answer") || request.purpose().equals("how")) {
                throw new IllegalStateException("our adapter, and a page's words");
            }
            return answer(request);
        });
        int starts = 0;
        for (String why = ""; why != null; starts++) { // each start gets as far as the next of our mistakes
            try {
                sit(1);
                why = null;
            } catch (IllegalStateException e) {
                why = e.getMessage();
                assertThat(why).contains("a mistake of ours, IllegalStateException at com.agenticsystemdesign.", "Mend it")
                        .doesNotContain("words");
                Result last = file().results().getLast();
                assertThat(last.stop().by()).as("it is saved, and nothing behind it was asked").isEqualTo(By.OUR_MISTAKE);
                assertThat(why).startsWith(last.of() + " " + last.who() + ": ");
            }
        }
        assertThat(starts).as("five mistakes, and the start that gets to the end").isEqualTo(6);
        for (Result result : file().results()) {
            boolean ours = List.of(Who.PLAIN_AGENT, Who.CAREFUL_AGENT).contains(result.who())
                    || result.who() == Who.MODULE && result.of().equals("C3/0");
            if (ours) {
                assertThat(result.stop().by()).isEqualTo(By.OUR_MISTAKE);
                assertThat(result.stop().what()).startsWith("IllegalStateException at com.agenticsystemdesign.")
                        .doesNotContain("words");
            } else {
                assertThat(result.stop()).as(result.of() + result.who()).isNull();
            }
        }
        assertThat(file().results()).hasSize(RESULTS);
    }

    // ── Nothing is mixed ─────────────────────────────────────────────

    /** A stop can leave half a line. And what other code, webs, keys or settings have made isn't mixed with this. */
    @Test
    void aFileIsCarriedOnOnlyByWhatMadeIt() throws IOException {
        sit(1);
        Path path = folder.resolve("exam.jsonl");
        String whole = Files.readString(path);
        Files.writeString(path, "{\"of\": \"M1/0\", \"wh", StandardOpenOption.APPEND);
        assertThat(file().results()).hasSize(RESULTS);
        assertThat(Files.readString(path)).isEqualTo(whole);

        Setup one = setup("one");
        for (Setup other : List.of(setup("two"),
                new Setup("exam", one.sources(), one.webs(), one.model(), one.settings(), "abc", one.day()),
                new Setup(one.set(), one.sources(), "others", one.model(), one.settings(), "abc", one.day()),
                new Setup(one.set(), one.sources(), one.webs(), "another", one.settings(), "abc", one.day()),
                new Setup(one.set(), one.sources(), one.webs(), one.model(), "another", "abc", one.day()))) {
            assertThatIllegalStateException().isThrownBy(() -> ResultsFile.open(path, other))
                    .withMessageContaining("was made by other code");
        }
        assertThat(ResultsFile.open(path, new Setup(one.set(), one.sources(), one.webs(), one.model(), one.settings(), "def",
                "2027-01-02")).results()).as("another day, or a commit that changed no source").hasSize(RESULTS);
    }

    @Test
    void oneChangedLetterInAnySourceMakesAnotherIdentity() throws IOException {
        Path module = folder.resolve("repo/problems/module");
        List<String> sources = List.of("src/main/A.java", "src/main/resources/web/p01.md", "src/test/java/B.java", "build.gradle.kts",
                "../../gradle/libs.versions.toml", "web-1.json", "web-2.json");
        for (String source : sources) {
            Path file = module.resolve(source).normalize();
            Files.createDirectories(file.getParent());
            Files.writeString(file, "one");
        }
        List<Path> webs = List.of(module.resolve("web-1.json"), module.resolve("web-2.json"));
        String before = Setup.sources(module, webs);
        assertThat(Setup.sources(module, webs)).isEqualTo(before);
        for (String source : sources) {
            Path file = module.resolve(source);
            Files.writeString(file, "two");
            assertThat(Setup.sources(module, webs)).as(source).isNotEqualTo(before);
            Files.writeString(file, "one");
        }
        Files.move(module.resolve("src/main/A.java"), module.resolve("src/main/C.java"));
        assertThat(Setup.sources(module, webs)).as("another name").isNotEqualTo(before);
    }

    // ── Which model ──────────────────────────────────────────────────

    /** Nothing may be written for a model that isn't there. */
    @Test
    void aModelThatCannotBeReachedIsNotedBeforeAnythingIsWritten() {
        assertThatIllegalStateException().isThrownBy(() -> Setup.localModel("http://127.0.0.1:1", "qwen3.5:4b"))
                .withMessageStartingWith("no answer from Ollama, so nothing is measured").withNoCause();
        assertThatIllegalStateException().as("the address holds a password").isThrownBy(() ->
                Setup.localModel("http://tamsin:sec ret@x", "qwen3.5:4b")).withNoCause()
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("ret@"));
        assertThatIllegalStateException().as("scripted").isThrownBy(() -> Setup.modelOf(agent))
                .withMessage("the exam is for a real model, not scripted");
        assertThat(Setup.modelOf(new AgentProperties(new AgentProperties.ModelSettings("anthropic", "qwen3.5:4b", 8_192, 32_768,
                Probe.PRICE), agent.ollama(), agent.anthropic(), 0.05, 400, Duration.ZERO, Duration.ZERO, agent.retry())))
                .isEqualTo("claude");
    }

    @Test
    void theSetupSaysWhichWeightsOnWhichOllama() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        Map.of("/api/tags", "{\"models\": [{\"name\": \"other\", \"digest\": \"0\"}, {\"name\": \"qwen3.5:4b\", "
                + "\"digest\": \"0123456789abcdef\"}]}", "/api/version", "{\"version\": \"0.40.26\"}").forEach((path, text) ->
                server.createContext(path, exchange -> {
                    exchange.sendResponseHeaders(200, text.length());
                    exchange.getResponseBody().write(text.getBytes(StandardCharsets.UTF_8));
                    exchange.close();
                }));
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            assertThat(Setup.localModel(url, "qwen3.5:4b")).isEqualTo("qwen3.5:4b (0123456789ab) on Ollama 0.40.26");
            assertThatIllegalStateException().isThrownBy(() -> Setup.localModel(url, "qwen3.5:9b"))
                    .withMessage("Ollama doesn't have qwen3.5:9b");
        } finally {
            server.stop(0);
        }
    }
}
