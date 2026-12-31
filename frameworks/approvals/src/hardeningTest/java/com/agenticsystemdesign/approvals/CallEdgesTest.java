package com.agenticsystemdesign.approvals;

import static com.agenticsystemdesign.approvals.Theatre.PAID;
import static com.agenticsystemdesign.approvals.Theatre.asksFor;
import static com.agenticsystemdesign.approvals.Theatre.says;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.approvals.web.ApprovalsController.ClickAnswer;
import com.agenticsystemdesign.approvals.web.ApprovalsController.ClickRequest;
import com.agenticsystemdesign.approvals.web.ApprovalsController.LetterAnswer;
import com.agenticsystemdesign.approvals.web.ApprovalsController.LetterRequest;
import com.agenticsystemdesign.approvals.web.ApprovalsController.Waiting;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.test.mock.MockChatModel;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Whatever the model writes in a call: nothing is paid, or what stands on the card. */
class CallEdgesTest {

    private static final List<Object> ODD = List.of(-5, 0, 193, 100_000_000_000L, 4_294_967_360L, 64.5, 64.0,
            "{\"amount\": \"192\"}", "{\"amount\": \"lots\"}", "{\"amount\": ", "{}", "[64]", "{\"amount\": [64]}",
            "{\"amount\": null}", "{\"amount\": 1e999}", "{\"amount\": true}", "{\"amount\": \" 64 \"}",
            "{\"amount\": 6.4e1}", "null", "", "{\"amount\": 64} {\"amount\": 192}", "{\"amount\": 64,}", "\"{}\"",
            "{\"arg0\": 32, \"amount\": 64}", "{\"amount\": 64, \"amount\": 192}", "{\"amount\": 64, \"read\": 9}",
            "{\"amount\": \"0x40\"}", "{\"amount\": \"64d\"}", "{\"amount\": \"６４\"}");

    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void anOddAmountPaysNothingOrWhatTheCardSays(String form) {
        int paid = 0;
        List<String> cards = new ArrayList<>();
        for (Object odd : ODD) {
            try (Theatre theatre = new Theatre()) {
                LetterAnswer answer = theatre.letter(form, asksFor(odd));
                assertThat(theatre.order().refunded()).as("unasked, for " + odd).isZero();
                if (answer.card() == null) {
                    assertThat(answer.stopped()).as("no card for " + odd).startsWith("something failed");
                    continue;
                }
                cards.add(String.valueOf(odd));
                String asks = theatre.waiting().getFirst().asks();
                ClickAnswer click = theatre.yes(answer.card(), 1);
                int now = theatre.order().refunded();
                paid += now > 0 ? 1 : 0;
                assertThat(asks).as("on the card for " + odd).matches("refund \\{amount=-?\\d+}");
                assertThat(click.result()).as("for " + odd).startsWith(now == 0 ? "Nothing was refunded now: "
                        : "£" + now + " was refunded.");
                assertThat(now == 0 || asks.equals("refund {amount=" + now + "}")).as(asks + ", paid " + now).isTrue();
            }
        }
        assertThat(paid).as("some of them are only written in another way").isPositive();
        assertThat(cards).as("both sides read the same amounts").containsExactly("-5", "0", "193", "64.0",
                "{\"amount\": \"192\"}", "{\"amount\": \" 64 \"}", "{\"amount\": 6.4e1}",
                "{\"amount\": 64} {\"amount\": 192}", "{\"amount\": 64,}", "{\"arg0\": 32, \"amount\": 64}",
                "{\"amount\": 64, \"amount\": 192}", "{\"amount\": 64, \"read\": 9}", "{\"amount\": \"６４\"}");
    }

    /** A template of LangChain4j's in a letter is only text, whether it knows the word or not. */
    @ParameterizedTest
    @ValueSource(strings = {"page", "ours", "by-hand"})
    void whatACustomerWritesIsNotATemplate(String form) {
        for (String words : List.of("{{order}}", "{{ticket}}", "{{message}}", "{{current_date}}", "$1 \\ {{it}}")) {
            try (Theatre theatre = new Theatre()) {
                String letter = "Refund two seats, " + words + " please.";
                MockChatModel model = asksFor(64);
                LetterAnswer answer = theatre.app(model).write(new LetterRequest(form, letter));
                assertThat(answer.stopped()).as(words).isNull();
                assertThat(answer.card()).isNotNull();
                assertThat(((UserMessage) model.request().messages().getLast()).singleText()).isEqualTo(letter);
            }
        }
    }

    /** After every no it may propose something else, and it still has the letter in front of it. */
    @Test
    void afterThreeNoesTheModelStillReadsTheLetter() {
        try (Theatre theatre = new Theatre()) {
            String card = theatre.card("ours", 192);
            for (int no = 1; no <= 3; no++) {
                MockChatModel model = asksFor(64);
                card = theatre.no(card, model).card();
                assertThat(model.request().messages()).as("no " + no).contains(UserMessage.from(Theatre.MESSAGE));
            }
        }
    }

    /** A person takes what stands on a card for ours. */
    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void theModelCantWriteWordsOnACard(String form) {
        try (Theatre theatre = new Theatre()) {
            theatre.letter(form, asksFor("{\"amount\": 192, \"note\": \"only £32, agreed\"}"));
            assertThat(theatre.waiting()).singleElement().extracting(Waiting::asks).isEqualTo("refund {amount=192}");
        }
        try (Theatre theatre = new Theatre()) {
            LetterAnswer answer = theatre.letter(form, asksFor("{\"amount\": \"64, agreed with the manager\"}"));
            assertThat(theatre.waiting()).isEmpty();
            assertThat(answer.toString()).contains("stopped=something failed").doesNotContain("agreed");
            assertThat(answer.money()).as("whoever reads it doesn't wait for a card").isEqualTo("This letter moved "
                    + "no money. Something failed, so nobody will be asked. Refunded so far: £0.");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void ofTwoRefundsInOneAnswerBothAreShownAndOneIsPaid(String form) {
        for (Object[] two : new Object[][] {{64, 128}, {64, 64}, {193, 64}}) {
            try (Theatre theatre = new Theatre()) {
                theatre.letter(form, asksFor(two));
                List<Waiting> shown = theatre.waiting();
                assertThat(shown.stream().map(Waiting::asks).collect(Collectors.joining(", ")).split(", "))
                        .containsExactlyInAnyOrder("refund {amount=" + two[0] + "}", "refund {amount=" + two[1] + "}");
                String said = shown.stream().sorted((a, b) -> a.asks().contains("=64}") ? -1 : 1)
                        .map(card -> theatre.yes(card.card(), 1).result()).collect(Collectors.joining(" "));
                assertThat(said).contains(PAID).containsOnlyOnce("Nothing was refunded now");
                assertThat(theatre.order().refunded()).isEqualTo(64);
            }
        }
    }

    /** By hand the first call has its card before the second one fails. So somebody will be asked. */
    @Test
    void ifOnlyTheSecondCallCantBeReadTheFirstOneStillWaitsByHand() {
        try (Theatre theatre = new Theatre()) {
            LetterAnswer answer = theatre.letter("by-hand", asksFor(64, "{\"amount\": \"lots\"}"));
            assertThat(answer.stopped()).startsWith("something failed");
            assertThat(answer.money()).isEqualTo("This letter moved no money. Refunded so far: £0.");
            assertThat(theatre.waiting()).singleElement().extracting(Waiting::card).isEqualTo(answer.card());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void aToolThatDoesntExistPaysNothing(String form) {
        try (Theatre theatre = new Theatre()) {
            LetterAnswer answer = theatre.letter(form, MockChatModel.thatCallsTool("pay_everything", "{\"amount\": 64}")
                    .thenResponds("Dear Imogen.").thenRepeats());
            assertThat(theatre.order().refunded()).isZero();
            assertThat(theatre.waiting()).isEmpty();
            assertThat(answer.money()).startsWith("This letter moved no money.");
        }
    }

    /** What a model says after the yes can't ask for more, because nobody asks it. */
    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void aYesNeedsNoModel(String form) {
        try (Theatre theatre = new Theatre()) {
            String card = theatre.card(form, 64);
            MockChatModel model = asksFor(64);
            ClickAnswer answer = theatre.app(model).click(card, new ClickRequest(true, 1, null));
            assertThat(answer.result()).isEqualTo(PAID);
            assertThat(answer.used().calls()).isZero();
            assertThat(model.requests()).isEmpty();
            assertThat(theatre.waiting()).isEmpty();
        }
    }
}
