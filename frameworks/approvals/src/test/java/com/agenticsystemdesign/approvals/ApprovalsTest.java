package com.agenticsystemdesign.approvals;

import static com.agenticsystemdesign.approvals.Theatre.CHANGED;
import static com.agenticsystemdesign.approvals.Theatre.IMOGEN;
import static com.agenticsystemdesign.approvals.Theatre.MESSAGE;
import static com.agenticsystemdesign.approvals.Theatre.PAID;
import static com.agenticsystemdesign.approvals.Theatre.asksFor;
import static com.agenticsystemdesign.approvals.Theatre.says;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.approvals.web.ApprovalsController.ClickAnswer;
import com.agenticsystemdesign.approvals.web.ApprovalsController.ClickRequest;
import com.agenticsystemdesign.approvals.web.ApprovalsController.LetterAnswer;
import com.agenticsystemdesign.approvals.web.ApprovalsController.Waiting;
import dev.langchain4j.test.mock.MockChatModel;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The lesson, one step after the other. LangChain4j's tool approval and the version by hand pass the same tests. */
class ApprovalsTest {

    @Retention(RetentionPolicy.RUNTIME)
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"ours", "by-hand"})
    @interface OursAndByHand { }

    // ── A refund asks a person ────────────────────────────────────────

    @OursAndByHand
    void everyRefundAsksAPersonFirst(String form) {
        for (int pounds : new int[] {1, 32, 64, 192}) {
            try (Theatre theatre = new Theatre()) {
                LetterAnswer answer = theatre.letter(form, asksFor(pounds));

                Waiting card = theatre.waiting().getFirst();
                assertThat(card.card()).isEqualTo(answer.card());
                assertThat(card.asks()).isEqualTo("refund {amount=" + pounds + "}");
                assertThat(card.order()).as("with its version").isEqualTo(theatre.order());
                assertThat(card.letter()).isEqualTo(MESSAGE);
                assertThat(answer.draft()).as("nobody writes while a card waits").isNull();
                assertThat(answer.money()).isEqualTo("This letter moved no money. Refunded so far: £0.");
                assertThat(theatre.order().refunded()).isZero();
            }
        }
    }

    @OursAndByHand
    void aDraftThatOnlyClaimsARefundStandsUnderALineOfOurs(String form) {
        try (Theatre theatre = new Theatre()) {
            theatre.office.counter(IMOGEN, 64); // so the order alone would seem to agree with the draft

            LetterAnswer answer = theatre.letter(form, says("Dear Imogen, I have processed your refund of £64."));

            assertThat(answer.money())
                    .isEqualTo("This letter moved no money. No refund was asked for. Refunded so far: £64.");
            assertThat(answer.draft()).contains("processed");
            assertThat(theatre.waiting()).isEmpty();
        }
    }

    // ── The filmed failure: the counter pays while the card waits ─────

    @Test
    void thePagesFormPaysTheLateYesAllTheSame() {
        try (Theatre theatre = new Theatre()) {
            lateYes(theatre, "page");
            assertThat(theatre.order().refunded()).as("two seats, £64").isEqualTo(128);
        }
    }

    @OursAndByHand
    void aYesCountsOnlyForTheOrderThatWasRead(String form) {
        try (Theatre theatre = new Theatre()) {
            ClickAnswer answer = lateYes(theatre, form);
            assertThat(answer.result()).isEqualTo(CHANGED);
            assertThat(theatre.order().refunded()).isEqualTo(64);
        }
    }

    private static ClickAnswer lateYes(Theatre theatre, String form) {
        theatre.letter(form, asksFor(64));
        Waiting read = theatre.waiting().getFirst();
        theatre.office.counter(IMOGEN, 64);
        return theatre.yes(read.card(), read.order().version());
    }

    @OursAndByHand
    void ofTwoCardsReadTogetherOnlyTheFirstPays(String form) {
        try (Theatre theatre = new Theatre()) {
            String one = theatre.card(form, 64);
            String two = theatre.card(form, 64);
            int read = theatre.order().version();

            assertThat(theatre.yes(one, read).result()).isEqualTo(PAID);
            assertThat(theatre.yes(two, read).result()).as("the agent's own refund changed the order too")
                    .isEqualTo(CHANGED);
            assertThat(theatre.order().refunded()).isEqualTo(64);
        }
    }

    // ── One yes, one payment ──────────────────────────────────────────

    @OursAndByHand
    void theSameYesPaysOnce(String form) throws Exception {
        try (Theatre theatre = new Theatre()) {
            String card = theatre.card(form, 64);

            var came = theatre.collide("update cards set asks = asks",
                    () -> theatre.yes(card, 1).result(), () -> theatre.yes(card, 1).result());

            assertThat(came).as("two clicks at the same moment").hasSize(2).containsOnlyOnce(PAID)
                    .hasAtLeastOneElementOfType(Conflict.class);
            assertThatThrownBy(() -> theatre.yes(card, theatre.order().version())).as("and again later")
                    .hasMessage("this card was answered before: look at the order");
            assertThat(theatre.order().refunded()).isEqualTo(64);
        }
    }

    // ── What the person hears ─────────────────────────────────────────

    /** LangChain4j gives its question out once, so our yes is lost and stays in the list. By hand it can be given again. */
    @OursAndByHand
    void ifTheTillFailsTheAnswerSaysSoAndNothingIsPaid(String form) throws Exception {
        try (Theatre theatre = new Theatre("jdbc:h2:mem:failing-" + form + ";LOCK_TIMEOUT=300")) {
            String card = theatre.card(form, 64);
            MockChatModel model = says("Dear Imogen.");

            ClickAnswer answer = theatre.whileTheOrderIsLocked(() ->
                    theatre.app(model).click(card, new ClickRequest(true, 1, null)));

            assertThat(answer.result()).isNull();
            assertThat(answer.stopped()).isEqualTo("something failed (QueryTimeoutException)");
            assertThat(model.requests()).as("no model reads our SQL").isEmpty();
            assertThat(theatre.order().refunded()).isZero();
            Waiting left = theatre.waiting().getFirst();
            if (form.equals("ours")) {
                assertThat(left.said()).isEqualTo("YES");
                assertThatThrownBy(() -> theatre.yes(card, 1)).isInstanceOf(Conflict.class);
            } else {
                assertThat(left.said()).isNull();
                assertThat(theatre.yes(card, 1).result()).isEqualTo(PAID);
            }
        }
    }

    @OursAndByHand
    void aNoPaysNothingAndItsReasonIsTold(String form) {
        try (Theatre theatre = new Theatre()) {
            String card = theatre.card(form, 192);
            MockChatModel model = asksFor(64); // after a no it may propose something else

            assertThatThrownBy(() -> theatre.app(model).click(card, new ClickRequest(true, 1, "yes, but only £64")))
                    .hasMessageContaining("a no needs a reason, and a yes can't have one");
            ClickAnswer answer = theatre.no(card, model);

            assertThat(answer.result()).isEqualTo("Nothing was refunded now: Two seats would be £64.");
            assertThat(theatre.order().refunded()).isZero();
            assertThatThrownBy(() -> theatre.yes(card, 1)).isInstanceOf(Conflict.class);
            if (form.equals("ours")) {
                assertThat(model.request().messages().toString()).contains("Two seats would be £64.");
                assertThat(theatre.waiting()).singleElement().extracting(Waiting::card).as("a new card")
                        .isEqualTo(answer.card()).isNotEqualTo(card);
                assertThat(theatre.yes(answer.card(), 1).result()).isEqualTo(PAID);
            }
        }
    }

    // ── A person may take days ────────────────────────────────────────

    @OursAndByHand
    void aCardOutlivesTheApp(String form, @TempDir Path folder) {
        String url = "jdbc:h2:file:" + folder.resolve("box");
        String card;
        try (Theatre theatre = new Theatre(url)) {
            card = theatre.card(form, 64);
        }
        try (Theatre restarted = new Theatre(url)) {
            assertThat(restarted.waiting()).singleElement().extracting(Waiting::card).isEqualTo(card);
            assertThat(restarted.yes(card, 1).result()).isEqualTo(PAID);
        }
        try (Theatre restarted = new Theatre(url)) {
            assertThat(restarted.order().refunded()).isEqualTo(64);
        }
    }
}
