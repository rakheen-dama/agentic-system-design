package com.agenticsystemdesign.approvals;

import static com.agenticsystemdesign.approvals.Theatre.PAID;
import static com.agenticsystemdesign.approvals.Theatre.asksFor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.agenticsystemdesign.approvals.web.ApprovalsController.ClickAnswer;
import com.agenticsystemdesign.approvals.web.ApprovalsController.ClickRequest;
import com.agenticsystemdesign.approvals.web.ApprovalsController.LetterAnswer;
import com.agenticsystemdesign.approvals.web.ApprovalsController.Waiting;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.test.mock.MockChatModel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/** Something breaks around a card. The answer stays true, and nobody reads the error's own text. */
class FailureEdgesTest {

    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void aCardThatCantBeWrittenIsNoCard(String form) {
        try (Theatre theatre = new Theatre()) {
            theatre.jdbc.sql("alter table cards add constraint secret check (asks is null)").update();
            MockChatModel model = asksFor(64);
            LetterAnswer answer = theatre.letter(form, model);
            assertThat(answer.stopped()).startsWith("something failed");
            assertThat(answer.draft()).isNull();
            assertThat(answer + "" + model.requests()).doesNotContainIgnoringCase("secret");
            assertThat(theatre.order().refunded()).isZero();
        }
    }

    /** For whoever runs the app: one line, with the letter or the card, and nothing that the model or H2 wrote. */
    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void whatStoppedIsInTheLogInOurWords(String form) throws Exception {
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        Logger ours = (Logger) LoggerFactory.getLogger(Approvals.class);
        ours.addAppender(log);
        log.start();
        try (Theatre theatre = new Theatre("jdbc:h2:mem:logged-" + form + ";LOCK_TIMEOUT=300")) {
            theatre.letter(form, asksFor("{\"amount\": \"64, agreed with the manager\"}"));
            String letter = theatre.jdbc.sql("select id from letters").query(String.class).single();
            String card = theatre.card(form, 64);
            theatre.whileTheOrderIsLocked(() -> theatre.yes(card, 1));
            assertThat(log.list).extracting(ILoggingEvent::getFormattedMessage).satisfiesExactly(
                    line -> assertThat(line).matches(letter + " stopped: something failed \\(\\w+\\)"),
                    line -> assertThat(line).isEqualTo(card + " stopped: something failed (QueryTimeoutException)"));
            assertThat(log.list).extracting(ILoggingEvent::getThrowableProxy).containsOnlyNulls();
        } finally {
            ours.detachAppender(log);
        }
    }

    /** With the page's form a model that fails after the payment leaves an error, and a card that looks open. */
    @Test
    void thePagesFormHidesAPaymentIfTheModelFailsAfterIt() {
        try (Theatre theatre = new Theatre()) {
            String card = theatre.card("page", 64);
            assertThatThrownBy(() -> theatre.app(MockChatModel.thatFails(new AuthenticationException("x")).thenRepeats())
                    .click(card, new ClickRequest(true, 1, null))).hasMessage("FAILED (AuthenticationException)");
            assertThat(theatre.order().refunded()).isEqualTo(64);
            assertThat(theatre.waiting()).singleElement().extracting(Waiting::said).isNull();

            String second = theatre.card("page", 64);
            theatre.yes(second, 2);
            assertThat(theatre.cards.find(second).result()).as("it keeps no result").isEqualTo("(not recorded)");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void aNoCountsAlsoIfTheModelFailsAfterIt(String form) {
        try (Theatre theatre = new Theatre()) {
            String card = theatre.card(form, 192);
            ClickAnswer answer = theatre.no(card,
                    MockChatModel.thatFails(new AuthenticationException("secret words")).thenRepeats());
            assertThat(answer.result()).isEqualTo("Nothing was refunded now: Two seats would be £64.");
            assertThat(answer.stopped()).as("by hand no model is asked").isEqualTo(
                    form.equals("ours") ? "FAILED (AuthenticationException)" : null);
            assertThat(answer.toString()).doesNotContain("secret");
            assertThat(theatre.waiting()).isEmpty();
        }
    }

    /** Such a call gets no card. But the stored one can stop being readable while its card waits. */
    @Test
    void aStoredCallThatTheToolCantReadAnyMoreEndsInWordsAndNoModelIsAsked() {
        try (Theatre theatre = new Theatre()) {
            String card = theatre.card("ours", 64);
            theatre.jdbc.sql("update letters set memory = replace(memory, '64}', 'true}')").update();
            theatre.jdbc.sql("update cards set request = replace(request, '64}', 'true}')").update();
            MockChatModel model = asksFor(64);
            ClickAnswer answer = theatre.app(model).click(card, new ClickRequest(true, 1, null));
            assertThat(answer.result()).isNull();
            assertThat(answer.stopped()).startsWith("something failed (");
            assertThat(model.requests()).isEmpty();
        }
    }

    /** A tool that was renamed while a card waited is a changed row too. */
    @Test
    void aDamagedRowPaysNothingOrWhatWasAskedAndTheAnswerIsTrue() {
        for (String damage : new String[] {"update letters set memory = 'x'", "update letters set memory = null",
                "update letters set memory = replace(memory, '64', '192')",
                "update letters set memory = replace(memory, 'Desk$Tools', 'Desk$Till')",
                "update cards set request = 'x'",
                "update cards set request = replace(request, 'Desk$Tools', 'Desk$Till')"}) {
            for (String form : new String[] {"ours", "by-hand"}) {
                try (Theatre theatre = new Theatre()) {
                    String card = theatre.card(form, 64);
                    theatre.jdbc.sql(damage).update();
                    ClickAnswer answer = theatre.yes(card, 1);
                    if (theatre.order().refunded() == 0) {
                        assertThat(answer.result()).as(form + ", " + damage).isNull();
                        assertThat(answer.stopped()).startsWith("something failed");
                        assertThat(theatre.waiting()).as("a yes of which nothing was paid is in the list").hasSize(1);
                    } else {
                        assertThat(answer.result()).as(form + ", " + damage).isEqualTo(PAID);
                        assertThat(theatre.order().refunded()).isEqualTo(64);
                    }
                }
            }
        }
    }
}
