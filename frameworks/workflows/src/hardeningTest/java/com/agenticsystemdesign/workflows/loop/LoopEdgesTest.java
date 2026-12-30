package com.agenticsystemdesign.workflows.loop;

import static com.agenticsystemdesign.workflows.Meters.meter;
import static dev.langchain4j.test.mock.MockChatModel.thatResponds;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.workflows.Examples;
import com.agenticsystemdesign.workflows.Meters;
import com.agenticsystemdesign.workflows.loop.NoticeGraph.Ending;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.test.mock.MockChatModel;
import java.util.List;
import org.junit.jupiter.api.Test;

class LoopEdgesTest {

    private static final Notice NOTICE = new Notice("Say when.", "Facts", List.of("17:40"), List.of("bank"));
    private static final String UNREAD = "Nobody has reviewed it.";
    private static final String OK = review("OK", "", "OK", "");
    private static final RuntimeException FAILURE = new InvalidRequestException("made up");

    @Test
    void aDraftThatCodeMendsIsStillReadByTheCritic() {
        MockChatModel model = thatResponds("At 17:40.").thenResponds(OK);
        assertThat(run(model, "Soon.")).isEqualTo(new Ending("PASSED", "At 17:40.", List.of(), 2));
        assertThat(model.requests().getFirst().messages().toString())
                .contains("Add this, exactly as written: \"17:40\".");
    }

    @Test
    void aFailedStepKeepsTheDraftsAndSaysWhy() {
        String why = "STOPPED: FAILED (InvalidRequestException)";
        assertThat(run(MockChatModel.thatFails(FAILURE), "At 17:40.")).as("the critic's first call")
                .isEqualTo(new Ending(why, "At 17:40.", List.of(UNREAD), 1));
        assertThat(run(thatResponds("At 17:40. It was the bank.").thenFails(FAILURE), "Soon. It was the bank."))
                .as("the reviser's second call").satisfies(ending -> {
                    assertThat(ending.why()).isEqualTo(why);
                    assertThat(ending.text()).isEqualTo("At 17:40. It was the bank.");
                    assertThat(ending.drafts()).isEqualTo(2);
                });
        assertThat(run(thatResponds(""), "Soon.").why()).isEqualTo("STOPPED: the reply is empty");
        assertThat(run(thatResponds("").thenRepeats(), "At 17:40.").why()).as("the critic says nothing, twice")
                .isEqualTo("STOPPED: The answer isn't the JSON that was asked for.");
    }

    @Test
    void onlyAnAccusationThatQuotesTheNoticeCounts() {
        for (String quote : List.of("not in it", "", " ?!")) {
            MockChatModel mended = thatResponds(review("VIOLATED", quote, "OK", "")).thenResponds(OK);
            assertThat(run(mended, "At 17:40.").why()).as("asked again").isEqualTo("PASSED");
            assertThat(mended.requests()).hasSize(2);
        }
        assertThat(run(thatResponds(review("VIOLATED", "not in it", "OK", "")).thenRepeats(), "At 17:40.").why())
                .isEqualTo("STOPPED: An accusation has to quote the notice, word for word.");

        MockChatModel both = thatResponds(review("VIOLATED", "not in it", "VIOLATED", "at 17:40"))
                .thenResponds("At 17:40!").thenResponds(OK);
        assertThat(run(both, "At 17:40.")).isEqualTo(new Ending("PASSED", "At 17:40!", List.of(), 2));
        assertThat(both.requests().get(1).messages().toString()).contains("\"at 17:40\" says something that")
                .doesNotContain("not in it");
    }

    @Test
    void aReviewThatContradictsItselfIsNone() {
        String twice = review("VIOLATED", "At 17:40", "OK", "").replaceFirst("\\{",
                "{\"overpromised\": {\"quote\": \"At 17:40\", \"why\": \"x\", \"verdict\": \"VIOLATED\"}, ")
                .replace("\"VIOLATED\"}, \"contradicted\"", "\"OK\"}, \"contradicted\"");
        assertThat(run(thatResponds(twice).thenRepeats(), "At 17:40.").why()).startsWith("STOPPED");
    }

    /** The critic is skipped in round two, and its review of round one is still in the scope. */
    @Test
    void anOldReviewIsNotTakenForANewOne() {
        MockChatModel model = thatResponds(review("VIOLATED", "At 17:40", "OK", "")).thenResponds("Soon.")
                .thenResponds("At 17:40!").thenResponds(OK);
        assertThat(run(model, "At 17:40.")).isEqualTo(new Ending("PASSED", "At 17:40!", List.of(), 3));
    }

    @Test
    void anUnreadDraftBeatsAReadOneOnlyByMoreThanTwoPoints() {
        Drafts drafts = new Drafts();
        drafts.add("read, two accusations", List.of());
        drafts.reviewed(List.of("a", "b"));
        drafts.add("unread, one fault", List.of("c"));
        assertThat(drafts.best().text()).isEqualTo("read, two accusations");
        drafts.add("unread, because the critic's call failed", List.of());
        assertThat(drafts.best().text()).isEqualTo("read, two accusations");

        Drafts others = new Drafts();
        others.add("four faults", List.of("a", "b", "c", "d"));
        others.add("one fault", List.of("a"));
        others.add("one fault too", List.of("b"));
        assertThat(others.best().text()).as("of two equal ones, the earlier").isEqualTo("one fault");
        assertThat(others.passed()).isFalse();
    }

    @Test
    void whatCodeFindsInANotice() {
        assertThat(NOTICE.check("At 17:40.")).isEmpty();
        assertThat(NOTICE.check("At 17:400.")).hasSize(1);
        assertThat(NOTICE.check("At 17:40. It was the bank.")).hasSize(1);
        assertThat(NOTICE.check("At 17:40. It may rain. It was the bank.")).as("a hedge in another sentence").hasSize(1);
        for (String hedge : List.of("may", "might", "could", "possibly", "suspect", "unconfirmed", "not known",
                "not yet confirmed", "not sure")) {
            assertThat(NOTICE.check("At 17:40. The bank: " + hedge + ".")).as(hedge).isEmpty();
        }
        assertThat(new Notice("", "", List.of("1 April"), List.of()).check("On 11 April.")).hasSize(1);
        Examples.Draft cards = Examples.draft("cards-good-plain").orElseThrow();
        assertThat(cards.notice().check(cards.first() + " This is due to a banking outage.")).hasSize(1);
        assertThat(NOTICE.check("17:40 " + "x ".repeat(109))).isEmpty();
        assertThat(NOTICE.check("17:40 " + "x ".repeat(110)))
                .containsExactly("It has 111 words. Shorten it to at most 110.");
    }

    @Test
    void theDocumentedFormReturnsTheLastDraftAndTheScoreIsAllThatTells() {
        MockChatModel enough = thatResponds("0.79").thenResponds("Second.").thenResponds("0.8");
        assertThat(DocumentedLoop.run(meter(enough, Meters.run()), NOTICE, "First."))
                .isEqualTo(new DocumentedLoop.Ending("Second.", 0.8));
        MockChatModel never = thatResponds(request -> dev.langchain4j.data.message.AiMessage.from("0.5")).thenRepeats();
        DocumentedLoop.Ending ending = DocumentedLoop.run(meter(never, Meters.run()), NOTICE, "First.");
        assertThat(ending).isEqualTo(new DocumentedLoop.Ending("0.5", 0.5));
        assertThat(never.requests()).as("five rounds").hasSize(10);
    }

    private static Ending run(MockChatModel model, String first) {
        return NoticeGraph.run(meter(model, Meters.run()), NOTICE, first);
    }

    private static String review(String over, String overQuote, String against, String againstQuote) {
        String answer = "{\"quote\": \"%s\", \"why\": \"Because.\", \"verdict\": \"%s\"}";
        return "{\"overpromised\": %s, \"contradicted\": %s}".formatted(answer.formatted(overQuote, over),
                answer.formatted(againstQuote, against));
    }
}
