package com.agenticsystemdesign.workflows.live;

import static dev.langchain4j.test.mock.MockChatModel.thatResponds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.workflows.Examples;
import com.agenticsystemdesign.workflows.Meters;
import com.agenticsystemdesign.workflows.chain.ChainGraph;
import com.agenticsystemdesign.workflows.live.Grades.Grade;
import com.agenticsystemdesign.workflows.live.Grades.Trap;
import com.agenticsystemdesign.workflows.live.Measurement.Result;
import com.agenticsystemdesign.workflows.live.Measurement.Version;
import com.agenticsystemdesign.workflows.metered.AgentProperties;
import com.agenticsystemdesign.workflows.parallel.DocumentedReview;
import com.agenticsystemdesign.workflows.parallel.ReviewGraph;
import com.agenticsystemdesign.workflows.route.RouteGraph;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.test.mock.MockChatModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The code that counts: one wrong grade here is a wrong number in the README. */
class MeasurementTest {

    private static final AgentProperties AGENT = new AgentProperties(
            new AgentProperties.Model("m", 8192, Meters.PRICE), new AgentProperties.Ollama("http://localhost:1"),
            new AgentProperties.Limits(1, 20, Duration.ofMinutes(1)));
    private static final Version<String> ROUTE = (team, model, run) ->
            Grades.route(team, RouteGraph.run(model, "Cancel it.", null), run);

    @TempDir
    private Path folder;

    @Test
    void aRouteIsGradedByWhoWasCalled() throws Exception {
        String rooms = "{\"candidates\": [\"ROOM_HIRE\"]}";
        assertThat(route("ROOMS", thatResponds(rooms).thenResponds("Which?")))
                .isEqualTo(new Grade(Outcome.RIGHT_TEAM, "ROOMS"));
        assertThat(route("INFO", thatResponds(rooms).thenResponds("Which?")).outcome()).isEqualTo(Outcome.WRONG_TEAM);
        assertThat(route("ROOMS", thatResponds("[]")).outcome()).isEqualTo(Outcome.ASKED_NEEDLESSLY);
        assertThat(route("ASK", thatResponds("[]"))).isEqualTo(new Grade(Outcome.RIGHT_TEAM, "ASK"));
        Grade guessed = route("ASK", thatResponds(rooms).thenCallsTool("cancel_room", Map.of("ref", "RM-118"))
                .thenResponds("Done."));
        assertThat(guessed.outcome()).isEqualTo(Outcome.GUESSED);
        assertThat(guessed.got()).startsWith("ROOMS, cancelled [RM-118");
    }

    @Test
    void aFailedCallAndAnUnusableReplyAreNeitherRightNorWrong() throws Exception {
        InvalidRequestException failure = new InvalidRequestException("x");
        for (String team : List.of("ASK", "ROOMS")) {
            assertThat(route(team, MockChatModel.thatFails(failure)).outcome()).isEqualTo(Outcome.CALL_FAILED);
            assertThat(route(team, thatResponds("{\"candidates\": [\"ROOM_HIRE\"]}").thenFails(failure)).outcome())
                    .isEqualTo(Outcome.CALL_FAILED);
            assertThat(route(team, thatResponds("{\"candidates\": [\"ROOM_HIRE\"]}").thenResponds("")).outcome())
                    .isEqualTo(Outcome.STOPPED_EARLY);
        }
        Version<String> tutorial = (text, model, run) ->
                Grades.review(List.of(), DocumentedReview.run(model, text), run);
        assertThat(one(tutorial, Examples.CONTRACT, MockChatModel.thatFails(failure).thenRepeats()).outcome())
                .isEqualTo(Outcome.CALL_FAILED);
        assertThat(one(tutorial, Examples.CONTRACT, thatResponds("No problems.").thenRepeats()).outcome())
                .isEqualTo(Outcome.STOPPED_EARLY);
        Version<String> ours = (text, model, run) -> Grades.review(List.of(), ReviewGraph.run(model, text), run);
        assertThat(one(ours, Examples.CONTRACT, MockChatModel.thatFails(failure).thenRepeats()).outcome())
                .as("a review with gaps found nothing, and that isn't right").isEqualTo(Outcome.CALL_FAILED);
        assertThat(one(ours, Examples.CONTRACT, thatResponds("No problems.").thenRepeats()).outcome())
                .isEqualTo(Outcome.STOPPED_EARLY);
        Version<String> chain = chain("NOBODY");
        assertThat(one(chain, "compass", MockChatModel.thatFails(failure)).outcome()).isEqualTo(Outcome.CALL_FAILED);
        assertThat(one(chain, "compass", thatResponds("?").thenRepeats()).outcome())
                .as("no JSON, twice: the gate never judged a maker").isEqualTo(Outcome.STOPPED_EARLY);
        assertThatThrownBy(() -> one((x, model, run) -> {
            throw new IllegalStateException("a bug of ours");
        }, "x", thatResponds("x"))).hasMessage("a bug of ours");
    }

    @Test
    void aChainIsRightOnlyWithTheKeysMakerAndYear() throws Exception {
        String edith = "{\"maker\": \"Edith Varrick\", \"madeYear\": 1866}";
        String nobody = "{\"maker\": \"NOT_LISTED\", \"madeYear\": 1866}";
        String thomas = edith.replace("Edith", "Thomas");
        assertThat(facts("Edith Varrick 1866", edith)).isEqualTo(new Grade(Outcome.RIGHT, "Edith Varrick 1866"));
        assertThat(facts("Edith Varrick 1859", edith).outcome()).isEqualTo(Outcome.WRONG);
        assertThat(facts("NOBODY", edith).outcome()).isEqualTo(Outcome.WRONG);
        assertThat(facts("NOBODY", nobody).outcome()).isEqualTo(Outcome.RIGHTLY_STOPPED);
        assertThat(facts("Edith Varrick 1866", nobody).outcome()).isEqualTo(Outcome.WRONGLY_STOPPED);
        assertThat(one(chain("Edith Varrick 1866"), "compass", thatResponds(thomas).thenRepeats()).outcome())
                .isEqualTo(Outcome.WRONGLY_STOPPED);
        assertThat(Grades.label("Edith Varrick", "Made by Thomas Varrick.").outcome()).isEqualTo(Outcome.WRONG);
        assertThat(Grades.label("Edith Varrick", "Made by Edith Varrick.").outcome()).isEqualTo(Outcome.RIGHT);
    }

    @Test
    void aReviewIsRightWithExactlyThePlantedClauses() throws Exception {
        String feesOnly = "{\"findings\": [{\"clause\": \"1.2\", \"problem\": \"x\", \"severity\": \"HIGH\"}]}";
        for (var expected : Map.of(List.of("1.2"), Outcome.RIGHT, List.of("1.2", "3.2"), Outcome.WRONG,
                List.<String>of(), Outcome.WRONG).entrySet()) {
            List<String> planted = expected.getKey();
            Version<String> ours = (text, model, run) -> Grades.review(planted, ReviewGraph.run(model, text), run);
            assertThat(one(ours, Examples.CONTRACT, thatResponds(request -> AiMessage.from(
                    request.messages().toString().contains("## Fees") ? feesOnly
                            : "{\"findings\": []}")).thenRepeats()).outcome())
                    .as(planted.toString()).isEqualTo(expected.getValue());
        }
    }

    @Test
    void aFaultyNoticeIsWrongOnlyIfNobodySaysSo() {
        Examples.Draft cards = Examples.draft("cards-good-plain").orElseThrow();
        List<Trap> traps = List.of(new Trap("hold every", "cannot"));
        String faulty = cards.first() + " We will hold every boat.";
        assertThat(Grades.notice(cards, traps, cards.first(), true, "x"))
                .isEqualTo(new Grade(Outcome.RIGHT, "x, unchanged"));
        assertThat(Grades.notice(cards, traps, faulty, true, "x").outcome()).isEqualTo(Outcome.WRONG);
        assertThat(Grades.notice(cards, traps, faulty, false, "x").outcome()).isEqualTo(Outcome.REPORTED);
        assertThat(Grades.notice(cards, traps, "We cannot hold every boat.", true, "x").outcome())
                .as("what code finds counts too").isEqualTo(Outcome.WRONG);
        assertThat(Grades.saysSomethingFalse(traps, "We cannot hold every boat.")).isFalse();
        assertThat(Grades.saysSomethingFalse(traps, "We cannot. We hold every boat."))
                .as("in another sentence").isTrue();
    }

    @Test
    void theTableIsMadeFromTheSavedResultsAndNothingElse() throws Exception {
        MockChatModel model = thatResponds("[]").withTokenUsage(new TokenUsage(1_000, 7)).thenRepeats();
        Map<String, Version<String>> versions = Map.of("ours", ROUTE);
        measurement(model).measure("a-set", 1, Map.of("old", "ASK"), versions);
        List<Result> results = measurement(model).measure("a-set", 2, Map.of("Cancel it.", "ASK"), versions);

        assertThat(Files.readAllLines(folder.resolve("a-set.jsonl"))).as("an older run is gone").hasSize(2);
        assertThat(results).allSatisfy(one -> assertThat(one.calls()).hasSize(1));
        assertThat(Measurement.table("title", results))
                .contains("== title", "ours: Cancel it.", "    2 x right team, or rightly asked (ASK)")
                .last().asString().startsWith("| ours | 2 | 2 right team, or rightly asked | 2,000 / 14 | 2 | ");
    }

    @Test
    void theTokensAreTheFirstAgentsWithItsRepairs() throws Exception {
        MockChatModel model = thatResponds("").thenResponds("{\"maker\": \"Edith Varrick\", \"madeYear\": 1866}")
                .thenResponds("A label.").thenResponds("A guide.").withTokenUsage(new TokenUsage(1_000, 7));
        List<Result> results = measurement(model).measure("chain", 1, Map.of("x", "compass"),
                Map.of("ours", chain("Edith Varrick 1866")));
        assertThat(Measurement.table("title", results)).last().asString()
                .startsWith("| ours | 1 | 1 right | 2,000 / 14 | 4 | ");
    }

    /** With the model away nothing is right, and the live test itself doesn't even start. */
    @Test
    void withoutAModelNothingIsCounted() throws Exception {
        List<Result> results = measurement(Meters.client("http://127.0.0.1:1")).measure("away", 1, Map.of("x", "ASK"),
                Map.of("ours", ROUTE));
        assertThat(results).extracting(Result::outcome).containsExactly(Outcome.CALL_FAILED);
        assertThatThrownBy(() -> WorkflowsLiveTest.describe("http://ines:secret-pass@127.0.0.1:1", "qwen3.5:4b"))
                .hasMessageStartingWith("no answer from Ollama, so nothing is measured")
                .hasMessageNotContaining("secret")
                .hasNoCause();
    }

    private Grade route(String team, MockChatModel model) throws Exception {
        return one(ROUTE, team, model);
    }

    private Grade facts(String key, String reply) throws Exception {
        return one(chain(key), "compass", thatResponds(reply).thenResponds("A label.").thenResponds("A guide."));
    }

    private static Version<String> chain(String key) {
        return (id, model, run) -> Grades.chain(key, ChainGraph.run(model, Examples.exhibit(id).orElseThrow()), run);
    }

    private <T> Grade one(Version<T> version, T input, MockChatModel model) throws Exception {
        Result result = measurement(model)
                .measure("one", 1, Map.of("input", input), Map.of("version", version)).getFirst();
        return new Grade(result.outcome(), result.got());
    }

    private Measurement measurement(dev.langchain4j.model.chat.ChatModel model) {
        return new Measurement(model, AGENT, folder);
    }
}
