package com.agenticsystemdesign.workflows;

import static com.agenticsystemdesign.workflows.Meters.client;
import static com.agenticsystemdesign.workflows.Meters.meter;
import static com.agenticsystemdesign.workflows.Meters.run;
import static dev.langchain4j.test.mock.MockChatModel.thatResponds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.agenticsystemdesign.workflows.chain.ChainGraph;
import com.agenticsystemdesign.workflows.chain.Exhibit;
import com.agenticsystemdesign.workflows.loop.Notice;
import com.agenticsystemdesign.workflows.loop.NoticeGraph;
import com.agenticsystemdesign.workflows.metered.Run;
import com.agenticsystemdesign.workflows.parallel.ContractReview;
import com.agenticsystemdesign.workflows.parallel.DocumentedReview;
import com.agenticsystemdesign.workflows.parallel.ReviewGraph;
import com.agenticsystemdesign.workflows.route.Fits.Team;
import com.agenticsystemdesign.workflows.route.RouteGraph;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.test.mock.MockChatModel;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** The lesson, one step after the other: what the framework runs, and the lines that are still ours. */
class WorkflowsTest {

    private static final String NO_FINDINGS = "{\"findings\": []}";

    // ── Route: exactly one team, or ask ───────────────────────────────

    @Test
    void aMessageThatFitsTwoTeamsIsAskedAboutAndHerPickThenCancelsOne() {
        String message = "I can't make Thursday, please cancel it.";
        MockChatModel router = thatResponds("{\"candidates\": [\"CLASS_BOOKINGS\", \"ROOM_HIRE\"]}");

        RouteGraph.Answer asked = RouteGraph.run(meter(router, run()), message, null);

        assertThat(asked.text()).startsWith("Is this about your class bookings or your room hire?");
        assertThat(asked.cancelled()).isEmpty();
        assertThat(router.requests()).as("no team started").hasSize(1);

        MockChatModel desk = MockChatModel.thatCallsTool("cancel_room", Map.of("ref", "RM-118"))
                .thenResponds("Your studio is cancelled.");

        RouteGraph.Answer picked = RouteGraph.run(meter(desk, run()), message, Team.ROOM_HIRE);

        assertThat(picked.text()).isEqualTo("Your studio is cancelled.");
        assertThat(picked.cancelled()).as("said by code, whatever the desk says").singleElement().asString()
                .startsWith("RM-118, Studio 2");
    }

    // ── Chain: no text from facts that nobody checked ─────────────────

    @Test
    void aMisreadFactGoesBackOnceAndNobodyNeverDoes() {
        Exhibit compass = Examples.exhibit("compass").orElseThrow();
        String thomas = "{\"maker\": \"Thomas Varrick\", \"madeYear\": 1866}";
        MockChatModel mended = thatResponds(thomas).thenResponds(thomas.replace("Thomas", "Edith"))
                .thenResponds("A label.").thenResponds("A guide.");

        ChainGraph.Ending done = ChainGraph.run(meter(mended, run()), compass);

        assertThat(done.why()).isEqualTo("DONE");
        assertThat(done.texts().facts()).hasToString("Made by: Edith Varrick\nMade in: 1866");
        assertThat(mended.requests().get(1).messages().toString())
                .contains("Thomas Varrick worked from 1815 to 1859, so not in 1866");
        assertThat(mended.requests().get(2).messages().toString()).as("the writer sees the facts, not the notes")
                .contains("Made by: Edith Varrick").doesNotContain("Curator's notes");

        MockChatModel wrongTwice = thatResponds(thomas).thenRepeats();
        assertThat(ChainGraph.run(meter(wrongTwice, run()), compass).why()).startsWith("STOPPED: maker: Thomas");
        assertThat(wrongTwice.requests()).as("one repair, and no text").hasSize(2);

        MockChatModel nobody = thatResponds("{\"maker\": \"NOT_LISTED\", \"madeYear\": 1866}").thenRepeats();
        assertThat(ChainGraph.run(meter(nobody, run()), compass).why()).startsWith("STOPPED: nobody");
        assertThat(nobody.requests()).as("\"I don't know\" is no mistake").hasSize(1);
    }

    // ── Parallel: name what didn't come back ──────────────────────────

    @Test
    void aSectionThatDidNotComeBackIsNamed() {
        ChatModel server = thatResponds(request -> {
            if (asksAbout("## Termination", request)) {
                throw new InvalidRequestException("made up");
            }
            return AiMessage.from(NO_FINDINGS);
        }).thenRepeats();

        ContractReview review = ReviewGraph.run(meter(server, run()), Examples.CONTRACT);

        assertThat(review.summary()).isEqualTo("INCOMPLETE: 4 of 5 sections reviewed. Not reviewed: Termination: "
                + "FAILED (InvalidRequestException). Problems found in the others: 0");

        Run paid = run();
        Throwable thrown = catchThrowable(() -> DocumentedReview.run(meter(server, paid), Examples.CONTRACT));
        assertThat(Failures.why(thrown)).as("the tutorial's form throws").contains("FAILED (InvalidRequestException)");
        assertThat(paid.trace()).as("four sections were read and paid for")
                .filteredOn(call -> call.outcome().equals("OK")).hasSize(4);

        ChatModel healthy = thatResponds(NO_FINDINGS).thenRepeats();
        assertThat(ReviewGraph.run(meter(healthy, run()), Examples.CONTRACT).summary())
                .isEqualTo("Review complete. Problems found: 0");
    }

    @Test
    void aServerThatSendsHeadersAndThenNothingEndsAtTheDeadline() throws Exception {
        Duration limit = Duration.ofSeconds(3);
        try (ModelServer server = new ModelServer(request -> request.contains("## Termination")
                ? ModelServer.neverEnds(100) : ModelServer.says(NO_FINDINGS))) {
            Run run = run();
            ContractReview review = assertTimeoutPreemptively(Duration.ofSeconds(25), () ->
                    ReviewGraph.run(meter(client(server.url()), run, limit), Examples.CONTRACT));
            assertThat(review.notReviewed()).containsExactly("Termination: TIMED_OUT (after 3000 ms)");
            assertThat(run.totals().calls()).isEqualTo(5);
            assertThat(run.totals().inFlightUsd()).as("nothing is held any more").isLessThan(1e-12);
        }
        try (ModelServer server = new ModelServer(request -> ModelServer.neverEnds(100))) {
            Run run = run(1, Duration.ofSeconds(1)); // less than one call may take
            ContractReview review = assertTimeoutPreemptively(Duration.ofSeconds(20), () ->
                    ReviewGraph.run(meter(client(server.url()), run, Duration.ofMinutes(1)), Examples.CONTRACT));
            assertThat(review.notReviewed()).as("the whole run ends on time too").hasSize(5);
        }
    }

    // ── Loop: which draft, and why it ended ───────────────────────────

    @Test
    void aLoopThatNeverPassesReturnsItsBestDraftAndSaysSo() {
        Notice notice = new Notice("Say when.", "Facts:\n- CONFIRMED: ...", List.of("17:40", "28 February"),
                List.of("gearbox"));
        MockChatModel reviser = thatResponds("At 17:40, because of the gearbox.").thenResponds("At 17:40.")
                .thenResponds("Soon.");

        NoticeGraph.Ending ending = NoticeGraph.run(meter(reviser, run()), notice, "Soon, because of the gearbox.");

        assertThat(ending.why()).isEqualTo("ROUNDS USED UP");
        assertThat(ending.drafts()).isEqualTo(4);
        assertThat(ending.text()).as("neither the first nor the last").isEqualTo("At 17:40.");
        assertThat(ending.open()).containsExactly("Add this, exactly as written: \"28 February\".",
                "Nobody has reviewed it.");

        String fine = "{\"quote\": \"\", \"why\": \"Nothing comes close.\", \"verdict\": \"OK\"}";
        MockChatModel critic = thatResponds("{\"overpromised\": %s, \"contradicted\": %s}".formatted(fine, fine));
        NoticeGraph.Ending right = NoticeGraph.run(meter(critic, run()), notice, "At 17:40 on 28 February.");
        assertThat(right).isEqualTo(new NoticeGraph.Ending("PASSED", "At 17:40 on 28 February.", List.of(), 1));
        assertThat(critic.requests()).as("code found nothing, and still somebody read it").hasSize(1);
    }

    // ── The meter: what a run may use, and what may be said about a failure ──

    @Test
    void fiveBranchesShareOneBudgetAndTheRefusedOnesAreNamed() {
        MockChatModel silent = thatResponds(NO_FINDINGS).thenRepeats(); // reports no tokens: charged at the worst case
        Run rich = run();
        ReviewGraph.run(meter(silent, rich), Examples.CONTRACT);
        double half = rich.totals().costUsd() / 2;

        MockChatModel server = thatResponds(NO_FINDINGS).thenRepeats();
        Run run = run(half, Duration.ofMinutes(1));
        ContractReview review = ReviewGraph.run(meter(server, run), Examples.CONTRACT);

        int sent = server.requests().size();
        assertThat(sent).isBetween(1, 4).isEqualTo(run.totals().calls());
        assertThat(run.totals().costUsd()).isLessThanOrEqualTo(half);
        assertThat(review.notReviewed()).hasSize(5 - sent)
                .allMatch(gap -> gap.endsWith(": the run's budget doesn't cover this call"));
    }

    @Test
    void aFailureShowsNeitherThePasswordNorTheProvidersWords() throws Exception {
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        log.start();
        root.addAppender(log);
        StringWriter shown = new StringWriter();
        try (ModelServer server = new ModelServer(request -> ModelServer.fails(400, "words of the provider"))) {
            for (String url : List.of(server.url(), server.url().replace("//", "//ines:secret-pass@"),
                    "http://ines:secret-pass@ 127.0.0.1", "ht!tp://ines:secret-pass@x")) {
                Run run = run();
                RouteGraph.Answer answer = RouteGraph.run(meter(client(url), run), "Is the pool open?", null);
                assertThat(answer.text()).startsWith("Sorry, I couldn't finish this.");
                assertThat(answer.stopped()).as("no polite question: the reason").startsWith("FAILED (");
                shown.append(answer.toString()).append(run.trace().toString());
                catchThrowable(() -> meter(client(url), run()).as("a", 10, 0.0).chat("x"))
                        .printStackTrace(new PrintWriter(shown));
            }
        } finally {
            root.detachAppender(log);
        }
        log.list.forEach(event -> shown.append(event.getFormattedMessage())
                .append(ThrowableProxyUtil.asString(event.getThrowableProxy())));
        assertThat(log.list).as("every failed call is logged").hasSizeGreaterThanOrEqualTo(8);
        assertThat(shown.toString()).contains("FAILED").doesNotContain("secret-pass", "words of the provider");
    }

    static boolean asksAbout(String heading, ChatRequest request) {
        return request.messages().toString().contains(heading);
    }
}
