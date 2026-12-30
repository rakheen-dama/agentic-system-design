package com.agenticsystemdesign.workflows.route;

import static com.agenticsystemdesign.workflows.Meters.meter;
import static com.agenticsystemdesign.workflows.Meters.run;
import static dev.langchain4j.test.mock.MockChatModel.thatResponds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.agenticsystemdesign.workflows.metered.Run;
import com.agenticsystemdesign.workflows.route.Fits.Team;
import com.agenticsystemdesign.workflows.route.RouteGraph.Answer;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.test.mock.MockChatModel;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Odd router answers never start a team, and a desk that has acted is never sent back. */
class RouteEdgesTest {

    private static final String ROOMS = "{\"candidates\": [\"ROOM_HIRE\"]}";
    private static final Map<String, String> STUDIO = Map.of("ref", "RM-118");

    @Test
    void anythingButAListOfKnownTeamsIsAQuestionAboutAllTeams() {
        for (String reply : List.of("", "  ", "null", "{}", "[]", "ROOM_HIRE", "[\"ROOM_HIRE\"]",
                "{\"candidates\": null}", "{\"candidates\": []}", "{\"candidates\": [null]}", "{\"candidates\": [1]}",
                "{\"candidates\": [\"1\"]}", "{\"candidates\": [\"\"]}", "{\"candidates\": [\"room_hire\"]}",
                "{\"candidates\": [\"SPA\"]}", "{\"candidates\": [\"ROOM_HIRE\", \"SPA\"]}",
                "{\"candidates\": [\"ROOM_HIRE\", null]}", "{\"candidates\": \"ROOM_HIRE\"}",
                "{\"candidates\": [\"ROOM_HIRE\"], \"unsure\": true}",
                "{\"candidates\": [\"CLASS_BOOKINGS\", \"ROOM_HIRE\"], \"candidates\": [\"ROOM_HIRE\"]}",
                ROOMS + ROOMS, ROOMS + " I think", "```json\n" + ROOMS + "\n```", "[".repeat(10_000),
                "Either {\"candidates\": [\"CLASS_BOOKINGS\"]} or " + ROOMS)) {
            MockChatModel model = thatResponds(reply).thenCallsTool("cancel_room", STUDIO).thenResponds("Done.");
            Answer answer = ask(model);
            assertThat(answer).as(reply).isEqualTo(new Answer("Is this about your class bookings or your room hire "
                    + "or opening hours, prices and rules or a payment? If not, please put it another way.",
                    List.of(), null));
            assertThat(model.requests()).hasSize(1);
        }
        MockChatModel twice = thatResponds("{\"candidates\": [\"ROOM_HIRE\", \"ROOM_HIRE\"]}")
                .thenResponds("Which one?");
        assertThat(ask(twice).text()).as("a team named twice is one team").isEqualTo("Which one?");
    }

    @Test
    void eachTeamHasItsOwnBranch() {
        Map<Team, String> prompts = Map.of(Team.CLASS_BOOKINGS, "CL-207", Team.ROOM_HIRE, "RM-118: Studio 2",
                Team.CENTRE_INFO, "Pool 07:00-21:00", Team.PAYMENTS, "membership £30");
        prompts.forEach((team, inItsPrompt) -> {
            MockChatModel model = thatResponds("{\"candidates\": [\"" + team + "\"]}").thenResponds("Here you are.");
            assertThat(ask(model).text()).isEqualTo("Here you are.");
            assertThat(model.lastRequest().messages().toString()).contains(inItsPrompt);
        });
    }

    @Test
    void whateverEndsADeskAfterItCancelledTheAnswerNamesTheCancellationAndNothingMoreIsCancelled() {
        MockChatModel silent = afterCancelling().thenResponds("").thenCallsTool("cancel_class", Map.of("ref", "CL-207"))
                .thenResponds("Done.");
        MockChatModel cutOff = afterCancelling().thenResponds(ChatResponse.builder()
                .aiMessage(AiMessage.from("I have not canc")).finishReason(FinishReason.LENGTH).build());
        MockChatModel busy = afterCancelling().thenFails(new RateLimitException("made up")).thenRepeats();
        assertStopped(silent, "the reply is empty", 3);
        assertStopped(cutOff, "the reply was cut off at its limit", 3);
        assertStopped(busy, "RATE_LIMITED (RateLimitException)", 5);
    }

    private static MockChatModel afterCancelling() {
        return thatResponds(ROOMS).thenCallsTool("cancel_room", STUDIO);
    }

    private static void assertStopped(MockChatModel model, String why, int calls) {
        Answer answer = ask(model);
        assertThat(answer.text()).isEqualTo(RouteGraph.SORRY);
        assertThat(answer.cancelled()).containsExactly("RM-118, Studio 2, Thursday 7 January 2027, 19:30");
        assertThat(answer.stopped()).isEqualTo(why);
        assertThat(model.requests()).hasSize(calls);
    }

    /** A mistyped model name must not read as a polite question, for every member and for ever. */
    @Test
    void aFailedRouterCallShowsItsReasonAndStartsNoTeam() {
        for (RuntimeException failure : List.of(new ModelNotFoundException("made up"),
                new ClassCastException("made up"))) {
            Answer answer = ask(MockChatModel.thatFails(failure).thenRepeats());
            assertThat(answer).isEqualTo(new Answer(RouteGraph.SORRY, List.of(),
                    "FAILED (" + failure.getClass().getSimpleName() + ")"));
        }
    }

    @Test
    void aWrongToolCallGoesBackToTheModel() {
        for (String arguments : List.of("{}", "{\"ref\": null}", "{\"ref\": {\"a\": 1}}", "{\"ref\": \"CL-207\"}",
                "broken")) {
            MockChatModel model = thatResponds(ROOMS).thenCallsTool("cancel_room", arguments)
                    .thenResponds("Which one?");
            assertThat(ask(model)).as(arguments).isEqualTo(new Answer("Which one?", List.of(), null));
        }
        MockChatModel small = thatResponds(ROOMS).thenCallsTool("cancel_room", Map.of("ref", " rm-118 "))
                .thenResponds("Done.");
        assertThat(ask(small).cancelled()).as("small letters are no other booking").hasSize(1);
        MockChatModel stranger = thatResponds(ROOMS).thenCallsTool("cancel_class", Map.of("ref", "CL-207"))
                .thenResponds("I can't do that.");
        assertThat(ask(stranger)).as("the class desk's tool")
                .isEqualTo(new Answer("I can't do that.", List.of(), null));
        assertThat(stranger.lastRequest().messages().toString()).contains("There is no such tool.");
    }

    @Test
    void aDeskThatNeverStopsCallingItsToolEndsAtTheRunsLimit() {
        MockChatModel model = thatResponds(request -> AiMessage.from(MockChatModel.toolCall("cancel_room", STUDIO)))
                .thenRepeats();
        Run run = run();
        Answer answer = RouteGraph.run(meter(model, run), "Cancel it.", Team.ROOM_HIRE);
        assertThat(answer.stopped()).isEqualTo("the run has made its 20 calls");
        assertThat(answer.cancelled()).as("once, however often it is asked").hasSize(1);
        assertThat(run.totals().calls()).isEqualTo(20);
    }

    @Test
    void aBugOfOursLeavesTheGraphWithItsOwnCause() {
        var tool = RouteGraph.build(meter(afterCancelling().thenResponds("Done."), run()), null);
        assertThat(catchThrowable(() -> RouteGraph.run(
                () -> tool.invoke(RouteGraph.inputs(new Centre(), "x")), new Centre())))
                .as("a tool without its bookings").hasRootCauseInstanceOf(NullPointerException.class);

        Map<String, Object> inputs = RouteGraph.inputs(new Centre(), "x");
        inputs.put("fits", "not what the conditions expect");
        var condition = RouteGraph.build(meter(thatResponds("x"), run()), new Centre());
        assertThat(catchThrowable(() -> RouteGraph.run(() -> condition.invoke(inputs), new Centre())))
                .hasStackTraceContaining("ClassCastException");
    }

    /** The two forms that the episode and the measurement put beside ours. */
    @Test
    void theDocumentedFormRunsTheOneTeamThatItsRouterPicksAndUnknownAsks() {
        for (var router : List.of(DocumentedRoute.Tutorial.class, DocumentedRoute.Rival.class)) {
            MockChatModel guesses = thatResponds("CLASS_BOOKINGS")
                    .thenCallsTool("cancel_class", Map.of("ref", "CL-207")).thenResponds("Cancelled.");
            Answer guessed = DocumentedRoute.run(router, meter(guesses, run()), "Cancel Thursday.");
            assertThat(guessed.cancelled()).hasSize(1);
            assertThat(guessed.text()).isEqualTo("Cancelled.");
            assertThat(DocumentedRoute.run(router, meter(thatResponds("UNKNOWN"), run()), "Cancel Thursday.").text())
                    .startsWith("Is this about ");
            assertThat(DocumentedRoute.run(router, meter(thatResponds("Both of them."), run()), "Cancel Thursday."))
                    .isEqualTo(new Answer(RouteGraph.SORRY, List.of(), "the reply isn't in the form that was asked for"));
        }
    }

    /** As LangChain4j's page on tools recommends. By default each of these would end the run without a reason. */
    @Test
    void theDocumentedFormsDesksMayCorrectAWrongToolCallToo() {
        for (AiMessage slip : List.of(AiMessage.from(MockChatModel.toolCall("list_bookings", Map.of())),
                AiMessage.from(MockChatModel.toolCall("cancel_room", "broken")))) {
            MockChatModel model = thatResponds("ROOM_HIRE").thenCallsTool("cancel_room", STUDIO)
                    .thenResponds(slip).thenResponds("Done.");
            Answer answer = DocumentedRoute.run(DocumentedRoute.Tutorial.class, meter(model, run()), "Cancel Thursday.");
            assertThat(answer.text()).isEqualTo("Done.");
            assertThat(answer.stopped()).isNull();
            assertThat(answer.cancelled()).hasSize(1);
        }
    }

    /** The framework would throw, as for a bug. */
    @Test
    void aToolCallFromAnAgentWithoutToolsIsAFailedCall() {
        Answer answer = ask(MockChatModel.thatCallsTool("cancel_room", STUDIO));
        assertThat(answer).isEqualTo(new Answer(RouteGraph.SORRY, List.of(), "FAILED (a tool call without tools)"));
    }

    private static Answer ask(MockChatModel model) {
        return RouteGraph.run(meter(model, run()), "Cancel it.", null);
    }
}
