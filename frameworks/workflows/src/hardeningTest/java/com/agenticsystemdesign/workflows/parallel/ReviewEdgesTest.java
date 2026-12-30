package com.agenticsystemdesign.workflows.parallel;

import static com.agenticsystemdesign.workflows.Meters.meter;
import static com.agenticsystemdesign.workflows.Meters.run;
import static dev.langchain4j.test.mock.MockChatModel.thatResponds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.agenticsystemdesign.workflows.Examples;
import com.agenticsystemdesign.workflows.Failures;
import com.agenticsystemdesign.workflows.metered.MeteredModel;
import com.agenticsystemdesign.workflows.metered.Run;
import com.agenticsystemdesign.workflows.parallel.ReviewGraph.Reviews;
import com.agenticsystemdesign.workflows.parallel.SectionResult.Finding;
import com.agenticsystemdesign.workflows.parallel.SectionResult.Severity;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.test.mock.MockChatModel;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class ReviewEdgesTest {

    private static final String NOTHING = "{\"findings\": []}";
    private static final String FEES = "{\"findings\": [{\"clause\": \"%s\", \"problem\": \"Unfair.\", "
            + "\"severity\": \"HIGH\"}]}";

    @Test
    void anAnswerThatCantBeUsedIsAMissingSectionAndNotAnEmptyList() {
        Run run = run();
        ReviewGraph.run(meter(thatResponds("?").thenRepeats(), run), Examples.CONTRACT);
        assertThat(run.totals().calls()).as("none is asked again").isEqualTo(5);
        for (String reply : List.of("", "null", "{}", "[{}]", "I couldn't read it. Expected form: " + NOTHING,
                NOTHING + " but clause 1.2 is unfair", "{\"findings\": null}", "{\"findings\": [null]}",
                "{\"findings\": [{}]}", "{\"findings\": [], \"error\": \"I couldn't read it\"}",
                FEES.formatted("1.2").replace("]}", "], \"findings\": []}"), FEES.formatted("9.9"),
                FEES.formatted("2.1"))) {
            ContractReview review = review(request -> asksAbout("## Fees", request) ? reply : NOTHING);
            assertThat(review.notReviewed()).as(reply).containsExactly("Fees: its answer can't be used");
            assertThat(review.summary()).startsWith("INCOMPLETE: 4 of 5");
        }
    }

    /** A section without a text: no slip of the model, so no gap in the review. */
    @Test
    void aBugOfOursInOneSectionIsNoMissingSection() throws Exception {
        List<Section> sections = List.of(new Section("Fees", "1.1 x"), new Section("Broken", null));
        try (var three = Executors.newFixedThreadPool(3)) {
            Reviews reviews = ReviewGraph.build(meter(thatResponds(NOTHING).thenRepeats(), run()), three);
            assertThat(catchThrowable(() -> reviews.all(sections, "x")))
                    .hasRootCauseInstanceOf(IllegalArgumentException.class);
        }
    }

    /** Without our gate a null ends in our own code. The live test counts that, and the demo says it. */
    @Test
    void aSlipInTheTutorialsFormIsAnOutcomeWithItsClass() {
        for (var slip : Map.of("{\"findings\": null}", "it threw NullPointerException", "No problems.",
                "the reply isn't in the form that was asked for").entrySet()) {
            Throwable thrown = catchThrowable(() -> Failures.documented(() -> DocumentedReview.run(
                    meter(thatResponds(slip.getKey()).thenRepeats(), run()), Examples.CONTRACT, null)));
            assertThat(Failures.why(thrown)).contains(slip.getValue());
        }
    }

    /** The last section answers first. */
    @Test
    void theFindingsAndTheGapsComeInTheOrderOfTheContract() {
        CountDownLatch laterOneAnswered = new CountDownLatch(1);
        ContractReview review = review(request -> {
            if (asksAbout("## Fees", request)) {
                await(laterOneAnswered);
                return FEES.formatted("1.2");
            }
            if (asksAbout("## Data protection", request)) {
                laterOneAnswered.countDown();
                return FEES.formatted("3.2");
            }
            return asksAbout("## Service levels", request) || asksAbout("## Termination", request) ? "" : NOTHING;
        });
        assertThat(review.findings()).containsExactly(new Finding("1.2", "Unfair.", Severity.HIGH),
                new Finding("3.2", "Unfair.", Severity.HIGH));
        assertThat(review.notReviewed()).extracting(gap -> gap.split(":")[0])
                .containsExactly("Service levels", "Termination");
    }

    /** The run's threads end with it: nothing more is sent, and nothing is held. */
    @Test
    void aCallerWhoLeavesStopsTheReview() throws Exception {
        CountDownLatch three = new CountDownLatch(3);
        MockChatModel server = thatResponds(request -> {
            three.countDown();
            await(new CountDownLatch(1));
            return AiMessage.from(NOTHING);
        }).thenRepeats();
        Run run = run();
        Thread caller = Thread.ofPlatform().start(() ->
                catchThrowable(() -> ReviewGraph.run(meter(server, run), Examples.CONTRACT)));
        assertThat(three.await(20, TimeUnit.SECONDS)).isTrue();
        caller.interrupt();
        caller.join(20_000);
        assertThat(caller.isAlive()).isFalse();
        assertThat(server.requests()).hasSize(3);
        assertThat(run.totals().calls()).isEqualTo(3);
    }

    /** The first three wait for each other, and then a little longer: long enough for a fourth to show up. */
    @Test
    void threeSectionsAreReadAtATimeInBothForms() {
        threeAtATime(model -> ReviewGraph.run(model, Examples.CONTRACT));
        threeAtATime(model -> DocumentedReview.run(model, Examples.CONTRACT, null));
    }

    private static void threeAtATime(Function<MeteredModel, ContractReview> form) {
        CountDownLatch three = new CountDownLatch(3);
        AtomicInteger inside = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        MockChatModel server = thatResponds(request -> {
            most.accumulateAndGet(inside.incrementAndGet(), Math::max);
            three.countDown();
            await(three);
            pause(300);
            inside.decrementAndGet();
            return AiMessage.from(NOTHING);
        }).thenRepeats();
        assertThat(form.apply(meter(server, run())).notReviewed()).isEmpty();
        assertThat(most).hasValue(3);
    }

    @Test
    void aReviewLeavesNoThreadBehind() throws Exception {
        Set<Thread> pools = ConcurrentHashMap.newKeySet();
        for (int i = 0; i < 20; i++) {
            review(request -> {
                Thread.getAllStackTraces().keySet().stream().filter(one -> one.getName().startsWith("pool-"))
                        .forEach(pools::add);
                return NOTHING;
            });
        }
        assertThat(pools).isNotEmpty();
        for (Thread thread : pools) {
            thread.join(10_000);
            assertThat(thread.isAlive()).isFalse();
        }
    }

    private static ContractReview review(Function<ChatRequest, String> answers) {
        MockChatModel server = thatResponds(request -> AiMessage.from(answers.apply(request))).thenRepeats();
        return ReviewGraph.run(meter(server, run()), Examples.CONTRACT);
    }

    private static boolean asksAbout(String heading, ChatRequest request) {
        return request.messages().toString().contains(heading);
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
