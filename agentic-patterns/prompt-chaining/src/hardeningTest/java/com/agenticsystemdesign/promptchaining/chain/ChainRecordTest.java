package com.agenticsystemdesign.promptchaining.chain;

import static com.agenticsystemdesign.promptchaining.chain.Harness.facts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.promptchaining.chain.ChainReport.Status;
import com.agenticsystemdesign.promptchaining.chain.ChainReport.Step;
import com.agenticsystemdesign.promptchaining.check.CheckedFacts;
import com.agenticsystemdesign.promptchaining.check.Outcome;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.exhibit.Maker;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import com.agenticsystemdesign.promptchaining.gateway.ModelException;
import com.agenticsystemdesign.promptchaining.gateway.ModelRequest;
import com.agenticsystemdesign.promptchaining.gateway.ScriptedModel;
import com.agenticsystemdesign.promptchaining.run.Run;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Passes that meet each other or break, and kept replies that are no longer good enough. */
class ChainRecordTest {

    private static final String EDITH = facts("Edith Varrick", 1866);
    private static final List<String> NEW_NOTES = List.of("Edith Varrick made it in 1866.", "The case is lost.");

    private final Harness museum = new Harness();
    private final ChainRecord compass = museum.record("compass");

    @Test
    void aKeptReplyGoesThroughTheGateAgain() {
        Exhibit exhibit = museum.exhibit("compass");
        ModelRequest request = FactsPrompt.request(exhibit, museum.makers);
        MakersFile corrected = new MakersFile(List.of(new Maker("Edith Varrick", 1870, 1884),
                new Maker("Thomas Varrick", 1815, 1868)));
        String thomas = facts("Thomas Varrick", 1866);
        museum.model.enqueueReply(EDITH).enqueueReply(thomas);
        compass.startPass("run-1", null);

        step(request, reply -> CheckedFacts.check(exhibit, museum.makers, reply));
        step(request, reply -> CheckedFacts.check(exhibit, museum.makers, reply));
        assertThat(museum.calls()).as("the same request and the same gate: reused").isEqualTo(1);

        CheckedFacts now = step(request, reply -> CheckedFacts.check(exhibit, corrected, reply));
        assertThat(museum.calls()).as("the gate has become stricter: asked again").isEqualTo(2);
        assertThat(now.sheet().maker()).isEqualTo("Thomas Varrick");
    }

    private CheckedFacts step(ModelRequest request, Function<String, Outcome<CheckedFacts>> gate) {
        return museum.gated.run(museum.run(8), compass, request, gate, FactsPrompt::repair);
    }

    @Test
    void ofTwoPassesAtOnceTheSecondWaitsAndPaysForNothing() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch mayAnswer = new CountDownLatch(1);
        museum.model.enqueue(request -> {
            asked.countDown();
            await(mayAnswer);
            return ScriptedModel.reply(EDITH);
        });

        CompletableFuture<ChainReport> first = CompletableFuture.supplyAsync(() -> museum.pass(compass));
        await(asked);
        CompletableFuture<ChainReport> second = CompletableFuture.supplyAsync(() -> museum.pass(compass));
        untilSomebodyWaits();
        ChainReport meanwhile = CompletableFuture.supplyAsync(compass::report).get(5, TimeUnit.SECONDS);
        mayAnswer.countDown();

        assertThat(meanwhile.status()).as("readable during a pass").isEqualTo(Status.RUNNING);
        assertThat(meanwhile.texts()).isEmpty();
        assertThat(first.get(5, TimeUnit.SECONDS).status()).isEqualTo(Status.DONE);
        assertThat(second.get(5, TimeUnit.SECONDS).steps()).hasSize(4).allMatch(Step::reused);
        assertThat(museum.calls()).isEqualTo(4);
    }

    @Test
    void aWaitingPassChangesNothingBeforeItsTurn() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch mayAnswer = new CountDownLatch(1);
        List<String> oldNotes = museum.exhibit("compass").notes();
        museum.model.respondWith(request -> request.purpose().equals(FactsPrompt.STEP) ? ScriptedModel.reply(EDITH)
                : Harness.echo(request));
        museum.model.enqueueReply(EDITH).enqueue(request -> {
            asked.countDown();
            await(mayAnswer);
            return Harness.echo(request);
        });

        CompletableFuture<ChainReport> first = CompletableFuture.supplyAsync(() -> museum.pass(compass));
        await(asked);
        CompletableFuture<ChainReport> second =
                CompletableFuture.supplyAsync(() -> museum.resumeWith(compass, NEW_NOTES));
        untilSomebodyWaits();
        ChainReport meanwhile = compass.report();
        mayAnswer.countDown();

        assertThat(meanwhile.notes()).as("the notes that the running pass works from").isEqualTo(oldNotes);
        assertThat(meanwhile.steps()).as("the waiting pass hasn't cleared it").hasSize(2);
        assertThat(first.get(5, TimeUnit.SECONDS)).matches(report -> report.status() == Status.DONE)
                .extracting(ChainReport::notes).isEqualTo(oldNotes);
        assertThat(second.get(5, TimeUnit.SECONDS)).matches(report -> report.status() == Status.DONE)
                .extracting(ChainReport::notes).isEqualTo(NEW_NOTES);
    }

    @Test
    void aRefusedReplyDoesNotReplaceTheOneThatPassed() {
        List<String> oldNotes = museum.exhibit("compass").notes();
        String thomas = facts("Thomas Varrick", 1866);
        museum.model.enqueueReply(EDITH);
        museum.pass(compass);
        museum.model.enqueueReply(thomas).enqueueReply(thomas);
        assertThat(museum.resumeWith(compass, List.of("Varrick, 1866.")).status()).isEqualTo(Status.STOPPED);
        int before = museum.calls();

        assertThat(museum.resumeWith(compass, oldNotes).steps()).as("the old notes again").allMatch(Step::reused);
        assertThat(museum.calls()).isEqualTo(before);
    }

    /** Built after the lock is free, a report could show the next caller's pass. */
    @Test
    void everyCallerGetsTheReportOfItsOwnPass() throws Exception {
        museum.model.enqueueReply(EDITH);
        museum.pass(compass);
        try (ExecutorService callers = Executors.newFixedThreadPool(8)) {
            List<Future<?>> all = IntStream.range(0, 8).<Future<?>>mapToObj(caller -> callers.submit(() -> {
                for (int i = 0; i < 2_000; i++) {
                    String runId = "run-" + caller + "-" + i;
                    ChainReport report = museum.chain.run(new Run(runId, 1.00, 8), compass, null);
                    assertThat(report.runId()).isEqualTo(runId);
                    assertThat(report.status()).isEqualTo(Status.DONE);
                }
            })).toList();
            for (Future<?> one : all) {
                one.get(60, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void anOutageStopsTheChainAtItsStepAndTheNextPassCarriesOn() {
        museum.model.enqueueReply(EDITH).enqueueFailure(
                new ModelException(ModelException.Kind.RETRYABLE, "no answer from Ollama", null));

        ChainReport stopped = museum.pass(compass);
        assertThat(stopped.status()).isEqualTo(Status.STOPPED);
        assertThat(stopped.stoppedAt()).isEqualTo("LABEL");
        assertThat(stopped.problems()).containsExactly("no answer from Ollama");

        ChainReport resumed = museum.pass(compass);
        assertThat(resumed.status()).isEqualTo(Status.DONE);
        assertThat(resumed.steps()).extracting(Step::reused).containsExactly(true, false, false, false);
    }

    @Test
    void aPassThatBreaksDoesNotStayRunningAndTheNextOneCanStart() throws Exception {
        museum.model.enqueueReply(EDITH).enqueue(request -> {
            throw new IllegalStateException("a bug");
        });

        assertThatIllegalStateException().isThrownBy(() -> museum.pass(compass)).withMessage("a bug");

        ChainReport broken = compass.report();
        assertThat(broken.status()).isEqualTo(Status.STOPPED);
        assertThat(broken.stoppedAt()).isEqualTo("LABEL");
        assertThat(broken.problems()).singleElement().asString().contains("unexpected error");
        // From another thread: the one that broke could take a lock that it still holds a second time.
        ChainReport resumed = CompletableFuture.supplyAsync(() -> museum.pass(compass)).get(5, TimeUnit.SECONDS);
        assertThat(resumed.status()).isEqualTo(Status.DONE);
    }

    private void untilSomebodyWaits() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!compass.passLock().hasQueuedThreads()) {
            assertThat(System.nanoTime()).as("the second pass never waited").isLessThan(deadline);
            Thread.sleep(1);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
