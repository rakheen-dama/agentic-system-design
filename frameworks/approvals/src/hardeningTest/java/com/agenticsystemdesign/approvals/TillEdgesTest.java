package com.agenticsystemdesign.approvals;

import static com.agenticsystemdesign.approvals.Theatre.CHANGED;
import static com.agenticsystemdesign.approvals.Theatre.IMOGEN;
import static com.agenticsystemdesign.approvals.Theatre.PAID;
import static com.agenticsystemdesign.approvals.Theatre.asksFor;
import static com.agenticsystemdesign.approvals.Theatre.says;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.approvals.metered.MeteredModel;
import com.agenticsystemdesign.approvals.web.ApprovalsController.ClickAnswer;
import com.agenticsystemdesign.approvals.web.ApprovalsController.LetterAnswer;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.test.mock.MockChatModel;
import java.sql.Connection;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;

/** The money, under collisions and odd clicks. */
class TillEdgesTest {

    private static final String HOLD_CARDS = "update cards set asks = asks";
    private static final String GEORGE = "BW-2950";

    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void theCounterPaysWhileTheYesIsAtTheTill(String form) throws Exception {
        try (Theatre theatre = new Theatre()) {
            String card = theatre.card(form, 64);
            List<Object> came = theatre.collide(
                    "update orders set refunded = refunded + 64, version = version + 1",
                    () -> theatre.yes(card, 1).result());
            assertThat(came).containsExactly(CHANGED);
            assertThat(theatre.order().refunded()).isEqualTo(64);
        }
    }

    @ParameterizedTest
    @CsvSource({"ours, true", "ours, false", "by-hand, true", "by-hand, false"})
    void ofAYesAndANoAtOnceOneCounts(String form, boolean yesFirst) throws Exception {
        try (Theatre theatre = new Theatre()) {
            String card = theatre.card(form, 64);
            Callable<?> yes = () -> theatre.yes(card, 1).result();
            Callable<?> no = () -> theatre.no(card, says("Dear Imogen.")).result();
            List<Object> came = theatre.collide(HOLD_CARDS, yesFirst ? yes : no, yesFirst ? no : yes);
            boolean paid = theatre.order().refunded() == 64;
            assertThat(came.get(paid == yesFirst ? 0 : 1)).as("paid: " + paid)
                    .isEqualTo(paid ? PAID : "Nothing was refunded now: Two seats would be £64.");
            assertThat(came.get(paid == yesFirst ? 1 : 0)).isInstanceOf(Conflict.class);
        }
    }

    /** As two processes would that both hold LangChain4j's question: the till alone has to stop the second. */
    @Test
    void oneYesUsedTwiceAtTheTillPaysOnce() throws Exception {
        try (Theatre theatre = new Theatre()) {
            String card = theatre.card("ours", 64);
            Callable<?> pay = () -> theatre.office.refund(IMOGEN, 64, card, 1);
            assertThat(theatre.collide("update orders set seats = seats", pay, pay))
                    .containsExactlyInAnyOrder(PAID, CHANGED);
            assertThat(theatre.order().refunded()).isEqualTo(64);
        }
    }

    @Test
    void withoutACardThatSaysSoNothingIsPaid() {
        try (Theatre theatre = new Theatre()) {
            assertThatThrownBy(() -> theatre.office.refund(IMOGEN, 64, "card-x", 1)).hasMessage("no such card");
            assertThat(theatre.order().refunded()).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void aSmallChangeIsANewVersionAndAYesToTheFutureDoesntCount(String form) {
        try (Theatre theatre = new Theatre()) {
            String card = theatre.card(form, 64);
            theatre.office.counter(IMOGEN, 1);
            assertThat(theatre.order().version()).isEqualTo(2);
            assertThat(theatre.yes(card, 3).result()).startsWith("Nothing was refunded now: the order has changed");
            assertThat(theatre.order().refunded()).isEqualTo(1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void aYesFromBeforeAResetIsOld(String form) {
        try (Theatre theatre = new Theatre()) {
            theatre.office.counter(IMOGEN, 32);
            String before = theatre.card(form, 64);
            int read = theatre.order().version();
            theatre.office.reset();
            assertThat(theatre.waiting()).isEmpty();
            assertThatThrownBy(() -> theatre.yes(before, read)).hasMessage("there is no such card");
            assertThat(theatre.order().refunded()).isZero();
            theatre.office.counter(IMOGEN, 1); // the second change since, as on the old screen
            String card = theatre.card(form, 64);
            assertThat(theatre.yes(card, read).result()).as("the number of a screen from before the reset")
                    .startsWith("Nothing was refunded now: the order has changed");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void moreThanIsLeftOrLessThanAPoundIsRefusedInWords(String form) {
        for (int pounds : new int[] {-5, 0, 129}) {
            try (Theatre theatre = new Theatre()) {
                theatre.office.counter(IMOGEN, 64);
                String card = theatre.card(form, pounds);
                assertThat(theatre.yes(card, 2).result()).isEqualTo("Nothing was refunded now: £" + pounds
                        + " can't be refunded on this order. Refunded so far: £64.");
                assertThat(theatre.order().refunded()).isEqualTo(64);
            }
        }
        try (Theatre theatre = new Theatre()) {
            for (int pounds : new int[] {193, 0, -5}) {
                assertThatThrownBy(() -> theatre.office.counter(IMOGEN, pounds)).isInstanceOf(Conflict.class);
            }
            assertThatThrownBy(() -> theatre.jdbc.sql("update orders set refunded = 193").update())
                    .as("whoever else writes to the table").isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void aNoWithABlankReasonIsNone() {
        assertThatThrownBy(() -> new Decision("card", false, 1, " \n")).hasMessageStartingWith("a no needs a reason");
    }

    /** All or nothing: a card without its letter would be a question that nobody can read. */
    @Test
    void aResetThatFailsHalfwayLeavesEverythingAsItWas() throws Exception {
        try (Theatre theatre = new Theatre("jdbc:h2:mem:reset;LOCK_TIMEOUT=300")) {
            theatre.office.counter(IMOGEN, 32);
            theatre.card("ours", 64);
            Order before = theatre.order();
            try (Connection somebody = theatre.hold(HOLD_CARDS)) {
                assertThatThrownBy(theatre.office::reset).isInstanceOf(QueryTimeoutException.class);
                somebody.rollback();
            }
            assertThat(theatre.order()).isEqualTo(before);
            theatre.office.reset();
            assertThat(theatre.waiting()).isEmpty();
            assertThat(theatre.jdbc.sql("select count(*) from letters").query(Integer.class).single()).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void aResetWhileTheModelReadsLeavesNoCard(String form) {
        try (Theatre theatre = new Theatre()) {
            LetterAnswer answer = theatre.letter(form, MockChatModel.thatResponds(request -> {
                theatre.office.reset();
                return AiMessage.from(MockChatModel.toolCall("refund", "{\"amount\": 64}"));
            }));
            assertThat(answer.stopped()).startsWith("something failed");
            assertThat(theatre.cards.waiting()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void anotherCustomersLetterIsAboutAnotherOrder(String form) {
        try (Theatre theatre = new Theatre()) {
            theatre.jdbc.sql("insert into orders (id, customer, seats, paid) values (?, 'George Pell', 4, 128)")
                    .param(GEORGE).update();
            String imogens = theatre.card(form, 64);
            MockChatModel model = asksFor(32);
            String georges = theatre.forms().get(form).answer(GEORGE, "One seat, please.", meter(model)).card();
            assertThat(model.request().messages().toString()).contains("George Pell").doesNotContain("Imogen");
            assertThat(theatre.waiting()).filteredOn(card -> card.card().equals(georges)).singleElement()
                    .satisfies(card -> {
                        assertThat(card.order()).isEqualTo(theatre.office.order(GEORGE));
                        assertThat(card.letter()).isEqualTo("One seat, please.");
                    });

            ClickAnswer answer = theatre.yes(georges, 1);

            assertThat(answer.result()).isEqualTo("£32 was refunded.");
            assertThat(answer.order()).as("as it is now").isEqualTo(theatre.office.order(GEORGE))
                    .extracting(Order::refunded).isEqualTo(32);
            assertThat(theatre.order().refunded()).isZero();
            assertThat(theatre.waiting()).as("what the till did stands on its own card only").singleElement()
                    .satisfies(card -> assertThat(card.card()).isEqualTo(imogens));
            assertThat(theatre.cards.find(imogens).result()).isNull();
        }
    }

    private static MeteredModel meter(MockChatModel model) {
        return Meters.meter(model, Meters.run());
    }
}
