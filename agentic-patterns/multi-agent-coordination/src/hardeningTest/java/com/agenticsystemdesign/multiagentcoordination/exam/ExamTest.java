package com.agenticsystemdesign.multiagentcoordination.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.multiagentcoordination.Evening;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.By;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.Stop;
import com.agenticsystemdesign.multiagentcoordination.gateway.AgentProperties;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelAdapter;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelRequest;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.multiagentcoordination.gateway.Price;
import com.agenticsystemdesign.multiagentcoordination.gateway.Retry;
import com.agenticsystemdesign.multiagentcoordination.gateway.ScriptedModel;
import com.agenticsystemdesign.multiagentcoordination.gateway.TokenEstimator;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import com.agenticsystemdesign.multiagentcoordination.run.LimitException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** The exam decides numbers and spends money, so it is tested like a guarantee: what it counts, what it pays, how it carries on. */
class ExamTest {

    private static final Mill MILL = Mill.load();
    private static final Price PRICE = new Price(0.10, 0.50, 0.01);
    private static final AgentProperties AGENT = agent(30, 2);

    @TempDir
    private Path folder;
    private final ScriptedModel model = new ScriptedModel();
    private AgentProperties agent = AGENT;
    private List<ExamLetter> letters;

    private static AgentProperties agent(int maxSteps, int tries) {
        return new AgentProperties(new AgentProperties.ModelSettings("scripted", "scripted", 8192, PRICE),
                new AgentProperties.Ollama("http://tamsin:secret@x"), new AgentProperties.Anthropic("secret", "x", "claude"), 0.02,
                maxSteps, Duration.ZERO, Duration.ZERO, new Retry(tries, Duration.ZERO, Duration.ZERO));
    }

    @BeforeEach
    void theFilmedLetters() throws IOException {
        try (InputStream file = ExamTest.class.getResourceAsStream("/filmed-letters.json")) {
            letters = ExamLetter.read(file, new ExamWorld(MILL)).subList(0, 2);
        }
        model.respondWith(ExamTest::answer);
    }

    private static ModelResponse answer(ModelRequest request) {
        boolean free = Evening.text(request).contains("MILL_FLOOR at 17:00");
        return ScriptedModel.reply(switch (request.purpose()) {
            case "music" -> Evening.music("M1", free ? "MILL_FLOOR 17:00" : "MILL_FLOOR 19:00");
            case "supper" -> Evening.supper("S10", free ? "MILL_FLOOR 17:00" : "MILL_FLOOR 19:00");
            case "games" -> Evening.games("G2", "YARD 17:00");
            default -> Evening.needs();
        });
    }

    private static Setup setup(String sources) {
        return new Setup("filmed", sources, "scripted", AGENT.toString(), "abc", "2027-01-01",
                JsonMapper.shared().createArrayNode());
    }

    private ResultsFile file() throws IOException {
        return ResultsFile.open(folder.resolve("exam.jsonl"), setup("one"));
    }

    private void sit(double budgetUsd) throws IOException {
        sit(model, budgetUsd);
    }

    private void sit(ModelAdapter with, double budgetUsd) throws IOException {
        sitIn(folder, with, budgetUsd);
    }

    private void sitIn(Path place, ModelAdapter with, double budgetUsd) throws IOException {
        try (Ledger ledger = Ledger.open(place.resolve("ledger/shadow.jsonl"), budgetUsd)) {
            new Exam(MILL, with, agent, ledger).sit(letters, ResultsFile.open(place.resolve("exam.jsonl"), setup("one")));
        }
    }

    private double spent() throws IOException {
        try (Ledger ledger = Ledger.open(folder.resolve("ledger/shadow.jsonl"), 1)) {
            return ledger.spentUsd();
        }
    }

    private static ModelException failure(ModelException.Kind kind, String text) {
        return new ModelException(kind, text, null);
    }

    private static double paidFor(ModelRequest request, ModelResponse reply) {
        return PRICE.cost(new Usage(TokenEstimator.estimate(request), reply.usage().outputTokens(), 0));
    }

    @Test
    void everyLetterGoesToEveryVersionOnceAndEveryCallIsSaved() throws IOException {
        sit(1);
        sit(1);
        List<Result> results = file().results();
        assertThat(results).hasSize(8).allMatch(result -> result.stop() == null && result.earlier().isEmpty());
        assertThat(results.stream().map(Result::version).toList()).as("who comes first takes turns").containsExactly(
                Version.SHARED_MAP, Version.ONE_READER, Version.IN_TURN, Version.TEAM,
                Version.ONE_READER, Version.IN_TURN, Version.TEAM, Version.SHARED_MAP);
        assertThat(model.received()).as("3 + 1 + 3 + 4 calls a letter, and none twice").hasSize(22);
        Result team = results.get(3);
        assertThat(team.calls()).hasSize(4).allMatch(call -> call.usd() > 0 && call.tokensRead() > 1_000
                && call.finish() == FinishReason.STOP && call.error() == null);
        assertThat(team.onTheWay()).singleElement().asString().contains("MILL_FLOOR is taken");
        assertThat(team.booked()).hasSize(3);
        assertThat(results.stream().flatMap(result -> result.calls().stream()).mapToDouble(Result.Call::usd).sum())
                .as("the ledger has the same calls").isCloseTo(spent(), within(1e-12));
        assertThat(Files.readString(folder.resolve("exam.jsonl"))).doesNotContain("secret");
    }

    /** What a plan calls "not wanted" has to stay that in the file: as "open" a silent mistake would become a needless stop. */
    @Test
    void whatTheTableAddsUpIsSavedAsItWas() throws IOException {
        letters = letters.subList(0, 1);
        ModelAdapter timed = new ScriptedModel() {
            @Override
            public ModelResponse complete(ModelRequest request) {
                try {
                    Thread.sleep(30);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                boolean says = request.purpose().equals("reader");
                String text = says ? Evening.needs("games.wanted", "NO") : answer(request).content();
                return new ModelResponse("timed", text, says ? FinishReason.STOP : FinishReason.LENGTH, new Usage(1_000, 90, 700),
                        0, says ? 5_000 : -1, 0);
            }
        };
        sit(timed, 1);
        Result reader = file().results().get(1);
        assertThat(reader.open().get(Part.GAMES)).isEqualTo(new Result.Open(false, "not wanted"));
        assertThat(reader.calls()).singleElement().satisfies(call -> {
            assertThat(call.ms()).as("what the model says").isEqualTo(5_000);
            assertThat(List.of(call.tokensRead(), call.cached(), call.tokensWritten())).containsExactly(1_000, 700, 90);
            assertThat(call.usd()).isEqualTo(PRICE.cost(new Usage(1_000, 90, 700)));
        });
        Result map = file().results().get(0);
        assertThat(map.calls()).allMatch(call -> call.ms() >= 30 && call.ms() < 5_000).as("it doesn't say: the clock")
                .allMatch(call -> call.finish() == FinishReason.LENGTH);
        assertThat(map.waited()).isBetween(30L, 20_000L);
    }

    // ── Stops, and what was paid ─────────────────────────────────────

    /** {@code kill -9} while each of the 22 calls is out: what stands on the disk then is what the next start finds. */
    @Test
    void stoppedAtAnyCallAndStartedAgainItComesToTheSameAndForgetsNoMoney() throws IOException {
        AtomicInteger sent = new AtomicInteger();
        DoubleAdder paid = new DoubleAdder();
        List<Double> paidBefore = Collections.synchronizedList(new ArrayList<>());
        model.respondWith(request -> {
            synchronized (paidBefore) { // three at once: one after the other here, so that a copy is of one moment
                copy(folder, folder.resolveSibling(folder.getFileName() + "-" + sent.incrementAndGet()));
                paidBefore.add(paid.sum());
                ModelResponse reply = answer(request);
                paid.add(paidFor(request, reply));
                return reply;
            }
        });
        sit(1);
        List<Result> whole = file().results();
        assertThat(sent).hasValue(22);

        for (int stop = 1; stop <= 22; stop++) {
            Path place = folder.resolveSibling(folder.getFileName() + "-" + stop);
            double before;
            try (Ledger ledger = Ledger.open(place.resolve("ledger/shadow.jsonl"), 1)) {
                before = ledger.spentUsd();
            }
            assertThat(before).as("call %d is out, and may be paid for", stop).isGreaterThan(paidBefore.get(stop - 1) + 0.0001);
            ScriptedModel again = new ScriptedModel().respondWith(ExamTest::answer);
            sitIn(place, again, 1);
            List<Result> results = ResultsFile.read(place.resolve("exam.jsonl")).results();
            assertThat(results).as("stopped at call %d", stop).hasSize(8);
            for (int i = 0; i < 8; i++) {
                assertThat(what(results.get(i))).isEqualTo(what(whole.get(i)));
            }
            double paidNow = again.received().stream().mapToDouble(request -> paidFor(request, answer(request))).sum();
            try (Ledger ledger = Ledger.open(place.resolve("ledger/shadow.jsonl"), 1)) {
                assertThat(ledger.spentUsd()).isCloseTo(before + paidNow, within(1e-12));
            }
        }
    }

    /** Without the hours: whoever of music and supper comes back first has the early one. */
    private static String what(Result result) {
        return result.letter() + " " + result.version() + " " + result.calls().size() + " calls " + new TreeSet<>(result.booked()
                .stream().map(Result.Placed::entry).toList()) + result.open() + result.stop();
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

    /** One failed try is the gateway's business. If the model stays away, the plan isn't a result, and its calls were paid for. */
    @Test
    void anOutageStopsTheExamAndIsNoAnswer() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        model.respondWith(request -> {
            int call = calls.incrementAndGet();
            if (call == 2 || call >= 6) {
                throw failure(ModelException.Kind.RETRYABLE, "Ollama returned 500");
            }
            return answer(request);
        });
        assertThatIllegalStateException().isThrownBy(() -> sit(1)).withMessageContaining("F1 IN_TURN has no answer (Ollama returned "
                + "500), and a plain letter has none either");
        assertThat(file().results()).extracting(Result::version).containsExactly(Version.SHARED_MAP, Version.ONE_READER);
        assertThat(file().results().getFirst().calls()).as("the failed try is there, and what it may have cost").hasSize(4)
                .filteredOn(call -> call.finish() == null).singleElement().satisfies(call -> {
                    assertThat(call.error()).isEqualTo("Ollama returned 500");
                    assertThat(call.usd()).isGreaterThan(0.0003);
                });
        double sofar = spent();
        assertThat(sofar).as("4 and 1 that are saved, 6 of the plan and 2 of the plain letter").isGreaterThan(13 * 0.0002);

        model.respondWith(ExamTest::answer);
        sit(1);
        assertThat(file().results()).as("it carries on with that letter").hasSize(8);
        assertThat(spent()).isGreaterThan(sofar + 17 * 0.0001);
    }

    /** Each start is stopped after two good calls. Without the ledger every one of them would begin at nothing. */
    @Test
    void theCapHoldsOverAnyNumberOfStartsLettersAndVersionsOfTheCode() throws IOException {
        DoubleAdder paid = new DoubleAdder();
        AtomicInteger calls = new AtomicInteger();
        model.respondWith(request -> {
            if (calls.incrementAndGet() % 10 > 2) {
                throw failure(ModelException.Kind.RETRYABLE, "gone");
            }
            ModelResponse reply = answer(request);
            paid.add(paidFor(request, reply));
            return reply;
        });
        String last = "";
        int starts = 0;
        while (!last.contains("the next call could go over") && starts++ < 200) {
            calls.set(0);
            Setup changed = new Setup(starts % 2 == 0 ? "filmed" : "exam", "code " + starts, "scripted", "s", "abc", "d",
                    JsonMapper.shared().createArrayNode());
            try (Ledger ledger = Ledger.open(folder.resolve("ledger/shadow.jsonl"), 0.05)) {
                new Exam(MILL, model, agent, ledger).sit(letters, ResultsFile.open(folder.resolve(starts + ".jsonl"), changed));
            } catch (IllegalStateException e) {
                last = e.getMessage();
            }
        }
        assertThat(last).contains("the next call could go over, so F1 ", "A new ledger starts when somebody moves this one away");
        assertThat(starts).isBetween(3, 100);
        assertThat(spent()).isLessThanOrEqualTo(0.05);
        assertThat(paid.sum()).isLessThan(spent());

        int received = model.received().size();
        assertThatIllegalStateException().isThrownBy(() -> sit(spent() + 0.0001)).withMessageContaining("could go over");
        assertThat(model.received()).as("and not one call more").hasSize(received);
    }

    /** Two of the three fit, whichever two come first. The third is refused before it is sent. */
    @Test
    void callsSideBySideAreCountedBeforeTheyAreSent() throws IOException {
        sit(1);
        double dearest = model.received().subList(0, 3).stream().mapToDouble(request ->
                PRICE.worstCase(TokenEstimator.estimate(request), request.maxOutputTokens())).max().orElseThrow();
        Files.delete(folder.resolve("exam.jsonl"));
        Files.delete(folder.resolve("ledger/shadow.jsonl"));
        model.reset();
        CountDownLatch third = new CountDownLatch(1);
        model.respondWith(request -> {
            try {
                third.await(300, TimeUnit.MILLISECONDS); // all three are on their way before the first one comes back
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return answer(request);
        });
        assertThatIllegalStateException().isThrownBy(() -> sit(2 * dearest)).withMessageContaining("so F1 SHARED_MAP isn't saved");
        assertThat(model.received()).hasSize(2);
        assertThat(file().results()).isEmpty();
    }

    @Test
    void aCallWaitsUntilTheOneBeforeItIsCounted() throws Exception {
        try (Ledger ledger = Ledger.open(folder.resolve("one.jsonl"), 1.00)) {
            FutureTask<Integer> second = new FutureTask<>(() -> ledger.reserve("second", 0.60));
            Thread other = new Thread(second);
            synchronized (ledger) {
                other.start();
                while (other.getState() != Thread.State.BLOCKED && other.isAlive()) {
                    Thread.onSpinWait();
                }
                ledger.reserve("first", 0.60);
            }
            assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(LimitException.class);
            assertThatThrownBy(() -> ledger.reserve("a cheap one", 0.01)).as("what is full stays full").isInstanceOf(
                    LimitException.class);
            ledger.settle(1, 0.10);
            assertThat(ledger.spentUsd()).isEqualTo(0.10);
        }
    }

    /** The first line of a call is written before it is sent: a stop leaves it, or half of the second one. */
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
        }
        assertThat(Files.readString(path)).startsWith(whole + "{\"call\":3,");
        assertThat(Exam.BUDGET_USD).isEqualTo(0.15);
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
        letters = letters.subList(0, 1);
        sit(new ScriptedModel() {
            @Override
            public ModelResponse complete(ModelRequest request) {
                return new ModelResponse("silent", answer(request).content(), FinishReason.STOP, new Usage(0, 0, 0), 0, -1, 0);
            }
        }, 1);
        assertThat(spent()).isGreaterThan(11 * 0.0003);
        assertThat(file().results().getFirst().calls()).allMatch(call -> call.usd() > 0.0003);
    }

    // ── Plans that are no answer ─────────────────────────────────────

    /** Claude refuses one letter, today and tomorrow. The others are asked all the same, and nothing is asked for ever. */
    @Test
    void aLetterThatFailsEveryTimeIsSavedAsNoAnswerAndTheExamGoesOn() throws IOException {
        String first = letters.getFirst().request();
        model.respondWith(request -> {
            if (Evening.text(request).contains(first) && request.purpose().equals("games")) {
                throw failure(ModelException.Kind.REJECTED, "Claude refused to answer");
            }
            return answer(request);
        });
        sit(1);
        List<Result> results = file().results();
        assertThat(results).hasSize(8);
        for (Result result : results) {
            boolean refused = result.letter().equals("F1") && result.version() != Version.ONE_READER;
            assertThat(result.stop()).as(result.letter() + " " + result.version())
                    .isEqualTo(refused ? new Stop(By.MODEL, "Claude refused to answer") : null);
            assertThat(result.earlier().size()).as("two tries before this one").isEqualTo(refused ? 2 * result.calls().size() : 0);
        }
        int asked = model.received().size();
        sit(1);
        assertThat(model.received()).as("the next start leaves it alone").hasSize(asked);
        assertThat(model.received()).filteredOn(request -> Evening.text(request).contains("We are 20, from six to nine"))
                .as("the plain letter that shows that the model is there: once a failed try").hasSize(9);
    }

    /** One plain letter gets through where three agents at once don't. That says nothing about the letter. */
    @Test
    void tooManyCallsAtOnceStopTheExamAndAreNoAnswer() throws IOException {
        model.respondWith(request -> {
            if (request.purpose().equals("games")) {
                throw failure(ModelException.Kind.RETRYABLE, "Claude returned 429 RATE_LIMIT_ERROR");
            }
            return answer(request);
        });
        assertThatIllegalStateException().isThrownBy(() -> sit(1)).withMessageContaining("F1 SHARED_MAP has no answer (Claude "
                + "returned 429 RATE_LIMIT_ERROR): nothing of it is saved");
        assertThat(file().results()).isEmpty();
        model.respondWith(ExamTest::answer);
        sit(1);
        assertThat(file().results()).hasSize(8).allMatch(result -> result.stop() == null);
    }

    /** It fails once, and then it doesn't: an answer like any other, and what the first try cost is not forgotten. */
    @Test
    void aPlanThatIsMadeAgainCountsOnce() throws IOException {
        AtomicInteger failures = new AtomicInteger();
        model.respondWith(request -> {
            if (request.purpose().equals("supper") && failures.incrementAndGet() <= 2) {
                throw failure(ModelException.Kind.RETRYABLE, "Ollama returned 500");
            }
            return answer(request);
        });
        sit(1);
        Result first = file().results().getFirst();
        assertThat(first.stop()).isNull();
        assertThat(first.calls()).hasSize(3);
        assertThat(first.earlier()).hasSize(4).filteredOn(call -> call.finish() == null).hasSize(2);
        double saved = file().results().stream().flatMap(one -> Stream.concat(one.calls().stream(), one.earlier().stream()))
                .mapToDouble(Result.Call::usd).sum();
        assertThat(spent()).as("and the plain letter").isBetween(saved + 0.0001, saved + 0.0005);
    }

    @Test
    void whatOurOwnLimitStopsIsSavedAsThatAndNotAskedAgain() throws IOException {
        agent = agent(2, 1);
        letters = letters.subList(0, 1);
        sit(1);
        sit(1);
        assertThat(file().results()).extracting(Result::version, Result::stop).containsExactly(
                tuple(Version.SHARED_MAP, new Stop(By.OUR_LIMIT, "STEPS")), tuple(Version.ONE_READER, null),
                tuple(Version.IN_TURN, new Stop(By.OUR_LIMIT, "STEPS")), tuple(Version.TEAM, new Stop(By.OUR_LIMIT, "STEPS")));
        assertThat(model.received()).hasSize(7);

        Files.delete(folder.resolve("exam.jsonl"));
        model.reset();
        ModelAdapter wordy = new ScriptedModel() {
            @Override
            public int estimateInput(ModelRequest request) {
                return 100_000;
            }

            @Override
            public ModelResponse complete(ModelRequest request) {
                throw new AssertionError("sent, though it doesn't fit");
            }
        };
        sit(wordy, 1);
        assertThat(file().results()).as("by the model's own estimate").hasSize(4)
                .allMatch(result -> result.stop().equals(new Stop(By.OUR_LIMIT, "CONTEXT")));
    }

    /** In TEAM's fourth call: its next look books something, and the plan looks right. */
    @Test
    void aMistakeOfOursIsNeverTheModelsAnswer() throws IOException {
        letters = letters.subList(0, 1);
        AtomicInteger calls = new AtomicInteger();
        model.respondWith(request -> {
            if (calls.incrementAndGet() == 11) {
                throw new IllegalStateException("our adapter, and a letter's words");
            }
            return answer(request);
        });
        sit(1);
        sit(1);
        assertThat(file().results()).hasSize(4);
        assertThat(file().results().subList(0, 3)).allMatch(result -> result.stop() == null);
        Stop stop = file().results().getLast().stop();
        assertThat(stop.by()).isEqualTo(By.OUR_MISTAKE);
        assertThat(stop.what()).startsWith("a mistake of ours: java.lang.IllegalStateException at ").doesNotContain("words");
    }

    /** In the first plan, beside a call that fails: it is ours, it costs what it may have cost, and the later plans have none. */
    @Test
    void aMistakeBelongsToItsOwnPlanAndComesBeforeAFailedCall() throws IOException {
        letters = letters.subList(0, 1);
        AtomicInteger calls = new AtomicInteger();
        model.respondWith(request -> {
            if (calls.incrementAndGet() <= 3 && request.purpose().equals("music")) {
                throw new IllegalStateException("our adapter");
            } else if (calls.get() <= 3 && request.purpose().equals("games")) {
                throw failure(ModelException.Kind.REJECTED, "Claude refused to answer");
            }
            return answer(request);
        });
        sit(1);
        List<Result> results = file().results();
        assertThat(results.getFirst().stop().by()).isEqualTo(By.OUR_MISTAKE);
        assertThat(results.subList(1, 4)).hasSize(3).allMatch(result -> result.stop() == null);
        assertThat(spent()).as("the call that ended in our mistake counts in full").isGreaterThan(results.stream()
                .flatMap(result -> result.calls().stream()).mapToDouble(Result.Call::usd).sum() + 0.0003);
    }

    /** One call fails and another isn't let through any more: perhaps it was an outage, so the plan is made again. */
    @Test
    void aFailedCallComesBeforeOurLimit() throws IOException {
        agent = agent(2, 1);
        letters = letters.subList(0, 1);
        model.respondWith(request -> {
            throw failure(ModelException.Kind.REJECTED, "gone");
        });
        assertThatIllegalStateException().isThrownBy(() -> sit(1)).withMessageContaining("F1 SHARED_MAP has no answer (gone)");
        assertThat(file().results()).isEmpty();
    }

    /** A stop can leave half a line. And what other code, letters or settings have made isn't mixed with this. */
    @Test
    void aFileIsCarriedOnOnlyByWhatMadeIt() throws IOException {
        sit(1);
        Path file = folder.resolve("exam.jsonl");
        String whole = Files.readString(file);
        Files.writeString(file, "{\"letter\": \"F1\", \"vers", StandardOpenOption.APPEND);
        assertThat(file().results()).hasSize(8);
        assertThat(Files.readString(file)).isEqualTo(whole);

        assertThatIllegalStateException().isThrownBy(() -> ResultsFile.open(file, setup("two")))
                .withMessageContaining("was made by other code");
        Setup one = setup("one");
        for (Setup other : List.of(
                new Setup("exam", one.sources(), one.model(), one.settings(), "abc", one.day(), one.letters()),
                new Setup(one.set(), one.sources(), "another", one.settings(), "abc", one.day(), one.letters()),
                new Setup(one.set(), one.sources(), one.model(), "another", "abc", one.day(), one.letters()))) {
            assertThatIllegalStateException().isThrownBy(() -> ResultsFile.open(file, other));
        }
        assertThat(ResultsFile.open(file, new Setup(one.set(), one.sources(), one.model(), one.settings(), "def", "2027-01-02",
                one.letters())).results()).as("another day, or a commit that changed no source").hasSize(8);
    }

    @Test
    void oneChangedLetterInAnySourceMakesAnotherIdentity() throws IOException {
        Path module = folder.resolve("repo/patterns/module");
        for (String source : List.of("src/main/A.java", "src/main/mill.yaml", "src/test/java/B.java", "build.gradle.kts",
                "../../gradle/libs.versions.toml", "letters.json")) {
            Path file = module.resolve(source).normalize();
            Files.createDirectories(file.getParent());
            Files.writeString(file, "one");
        }
        Path letters = module.resolve("letters.json");
        String before = Setup.sources(module, letters);
        assertThat(Setup.sources(module, letters)).isEqualTo(before);
        for (String source : List.of("src/main/A.java", "src/main/mill.yaml", "src/test/java/B.java", "build.gradle.kts",
                "../../gradle/libs.versions.toml", "letters.json")) {
            Path file = module.resolve(source);
            Files.writeString(file, "two");
            assertThat(Setup.sources(module, letters)).as(source).isNotEqualTo(before);
            Files.writeString(file, "one");
        }
        Files.move(module.resolve("src/main/A.java"), module.resolve("src/main/C.java"));
        assertThat(Setup.sources(module, letters)).as("another name").isNotEqualTo(before);
    }

    /** Nothing may be written for a model that isn't there. */
    @Test
    void aModelThatCannotBeReachedIsNotedBeforeAnythingIsWritten() {
        assertThatIllegalStateException().isThrownBy(() -> Setup.localModel("http://127.0.0.1:1", "qwen3.5:4b"))
                .withMessageStartingWith("no answer from Ollama, so nothing is measured").withNoCause();
        assertThatIllegalStateException().as("scripted").isThrownBy(() -> Setup.modelOf(AGENT))
                .withMessage("the exam is for a real model, not scripted");
        assertThat(Setup.modelOf(new AgentProperties(new AgentProperties.ModelSettings("anthropic", "qwen3.5:4b", 8192, PRICE),
                AGENT.ollama(), AGENT.anthropic(), 0.02, 30, Duration.ZERO, Duration.ZERO, AGENT.retry()))).isEqualTo("claude");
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
