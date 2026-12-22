package com.agenticsystemdesign.guiagent;

import static com.agenticsystemdesign.guiagent.Harness.OKAFOR_REQUEST;
import static com.agenticsystemdesign.guiagent.Pages.OKAFOR;
import static com.agenticsystemdesign.guiagent.Pages.ROUND;
import static com.agenticsystemdesign.guiagent.Pages.SITE;
import static com.agenticsystemdesign.guiagent.Pages.cancelled;
import static com.agenticsystemdesign.guiagent.Pages.onTheList;
import static com.agenticsystemdesign.guiagent.Pages.withPhoneOrder;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guiagent.agent.TaskReply;
import com.agenticsystemdesign.guiagent.agent.TaskReply.Kind;
import com.agenticsystemdesign.guiagent.browser.Look;
import com.agenticsystemdesign.guiagent.browser.Verdict;
import com.agenticsystemdesign.guiagent.gateway.ModelException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** After the person says yes: the press is bound to the row on the card, and "done" to a freshly loaded page. */
class ApprovedPressTest {

    private static final List<String> ON_THE_LIST = onTheList(ROUND);
    /** After Ms Farrow's phone order every later row has moved down one: Mrs Okafor's button is now number 21. */
    private static final Look MOVED = Pages.tomorrow(14, withPhoneOrder(ON_THE_LIST));
    private static final String OKAFOR_CANCELLED = OKAFOR + " | Cancelled";

    @Test
    void aRowThatMovedIsFoundAgainAndPressedOnce() {
        ScriptedBrowser browser = new ScriptedBrowser().looks(Pages.today(1), Pages.tomorrow(4), MOVED,
                Pages.tomorrow(25, cancelled(withPhoneOrder(ON_THE_LIST), OKAFOR)))
                .verdicts(Verdict.UNKNOWN, Verdict.CHANGED, Verdict.PRESSED);
        Harness harness = Harness.with(browser).presses(2, 10);

        TaskReply done = approve(harness, browser, true);

        assertThat(browser.presses()).containsExactly("press 2", "press 10", "press 21");
        assertThat(harness.model.received()).as("nobody asks the model which row is hers now").hasSize(2);
        assertThat(done.kind()).isEqualTo(Kind.DONE);
        assertThat(done.text()).isEqualTo("Done. The page shows: \"" + OKAFOR_CANCELLED + "\".");

        // Without the pattern: Playwright's click on the button that was seen, which now stands in Mr Novak's row.
        List<String> novakCancelled = cancelled(withPhoneOrder(ON_THE_LIST), ROUND.get(2));
        ScriptedBrowser plain = new ScriptedBrowser().looks(Pages.today(1), Pages.tomorrow(4),
                Pages.tomorrow(14, novakCancelled));
        Harness without = Harness.with(plain).presses(2, 10);
        without.model.enqueueReply("The meal for Mrs Okafor has been successfully cancelled.");

        TaskReply claimed = approve(without, plain, false);

        assertThat(plain.presses()).containsExactly("press 2 unguarded", "press 10 unguarded");
        assertThat(without.lastToldModel()).as("the page the model was shown says otherwise")
                .contains("row: 12:00 | Mr P. Novak | 31 Mill Lane | Cottage pie | Cancelled")
                .contains("button \"Cancel\" in row: " + OKAFOR + " | On the list");
        assertThat(claimed.kind()).isEqualTo(Kind.ANSWERED);
        assertThat(claimed.text())
                .isEqualTo("The agent says: \"The meal for Mrs Okafor has been successfully cancelled.\"");

        // And if that run has to stop after the unguarded press, it can't say that no order was changed.
        ScriptedBrowser stopped = new ScriptedBrowser().looks(Pages.today(1), Pages.tomorrow(4),
                Pages.tomorrow(14, novakCancelled));
        Harness failing = Harness.with(stopped).presses(2, 10);
        failing.model.enqueueFailure(new ModelException(ModelException.Kind.REJECTED, "the model refused", null));
        TaskReply afterPress = approve(failing, stopped, false);
        assertThat(afterPress.kind()).isEqualTo(Kind.UNPROVEN);
        assertThat(afterPress.text()).doesNotContain("No order was changed").endsWith("I won't press it again.");
    }

    @Test
    void aRowThatReadsDifferentlyIsNoLongerApproved() {
        // Her meal is now soup, and hers is the only Cancel button on the page.
        List<String> soup = new ArrayList<>(ROUND.stream().map(r -> r + " | Cancelled").toList());
        soup.set(3, "12:15 | Mrs A. Okafor | 14 Mill Lane | Lentil soup | On the list");
        // Two rows read exactly as approved: a card couldn't say which.
        List<String> twins = new ArrayList<>(ON_THE_LIST);
        twins.add(4, OKAFOR + " | On the list");
        // Her very row, under the next day's heading.
        Look nextDay = Pages.look(SITE + "/tomorrow", "Wednesday's round: 6 January 2027", 14, ON_THE_LIST, true);

        for (Look after : List.of(Pages.tomorrow(14, soup), Pages.tomorrow(14, twins), nextDay)) {
            ScriptedBrowser browser = new ScriptedBrowser().looks(Pages.today(1), Pages.tomorrow(4), after)
                    .verdicts(Verdict.UNKNOWN, Verdict.CHANGED);
            TaskReply refused = approve(Harness.with(browser).presses(2, 10), browser, true);

            assertThat(refused.kind()).as(after.page()).isEqualTo(Kind.REFUSED);
            assertThat(refused.text()).isEqualTo(
                    "Nothing was pressed: no row reads as the one you approved any more. Please ask again.");
            assertThat(browser.presses()).containsExactly("press 2", "press 10");
            assertThat(browser.closed()).isTrue();
        }
    }

    @Test
    void itIsDoneOnlyWhenAFreshPageShowsThatThisRowChanged() {
        Look unchanged = Pages.tomorrow(14);
        List<String> again = new ArrayList<>(ON_THE_LIST);
        again.add(3, OKAFOR_CANCELLED); // her meal was cancelled once before, then ordered again
        Look olderCancelled = Pages.tomorrow(4, again);
        Look onlyTheOlderRow = Pages.tomorrow(14, again.stream().filter(r -> !r.endsWith("On the list")
                || !r.startsWith(OKAFOR)).toList()); // her row has gone, and no new "Cancelled" row came
        Look changed = Pages.tomorrow(14, cancelled(ON_THE_LIST, OKAFOR));
        // Her row cancelled, but under the next day's heading: not the page that was pressed.
        Look nextDay = Pages.look(SITE + "/tomorrow", "Wednesday's round: 6 January 2027", 14,
                cancelled(ON_THE_LIST, OKAFOR), true);
        // One more "Cancelled" row like hers, while her row is still on the list: another order was cancelled.
        List<String> another = new ArrayList<>(ON_THE_LIST);
        another.add(3, OKAFOR_CANCELLED);
        Look stillThere = Pages.tomorrow(14, another);

        record Case(Verdict verdict, Look card, Look fresh, Kind kind, String text) { }
        for (Case c : List.of(
                new Case(Verdict.PRESSED, Pages.tomorrow(4), unchanged, Kind.UNPROVEN, "The button was pressed, but"),
                new Case(Verdict.PRESSED, olderCancelled, onlyTheOlderRow, Kind.UNPROVEN, "The button was pressed, but"),
                new Case(Verdict.UNKNOWN, Pages.tomorrow(4), changed, Kind.DONE, "Done. The page shows"),
                new Case(Verdict.PRESSED, Pages.tomorrow(4), nextDay, Kind.UNPROVEN, "The button was pressed, but"),
                new Case(Verdict.PRESSED, Pages.tomorrow(4), stillThere, Kind.UNPROVEN, "The button was pressed, but"),
                new Case(Verdict.UNKNOWN, Pages.tomorrow(4), unchanged, Kind.UNPROVEN,
                        "The button may have been pressed; I can't tell"))) {
            ScriptedBrowser browser = new ScriptedBrowser().looks(Pages.today(1), c.card(), c.fresh())
                    .verdicts(Verdict.UNKNOWN, c.verdict());
            int number = Pages.button(c.card(), OKAFOR).number();
            Harness harness = Harness.with(browser).presses(2, number);
            String card = harness.agent.start(OKAFOR_REQUEST, true, null).card().id();
            int before = browser.log().size();

            TaskReply reply = harness.agent.decide(card, true).orElseThrow();

            assertThat(reply.kind()).as(c.toString()).isEqualTo(c.kind());
            assertThat(reply.text()).startsWith(c.text());
            if (c.kind() == Kind.UNPROVEN) {
                assertThat(reply.text()).endsWith("Please look at the list yourself before anyone tries again."
                        + " I won't press it again.");
            }
            assertThat(browser.logAfter(before)).as("one press, then a freshly loaded page")
                    .startsWith("press " + number, "open " + SITE + "/tomorrow", "look").endsWith("close")
                    .filteredOn(entry -> entry.startsWith("press")).hasSize(1);
        }
    }

    /** The coordinator's request, the card, and the person's answer. */
    private static TaskReply approve(Harness harness, ScriptedBrowser browser, boolean checks) {
        TaskReply card = harness.agent.start(OKAFOR_REQUEST, checks, null);
        assertThat(card.kind()).isEqualTo(Kind.HELD);
        assertThat(card.card().row()).isEqualTo(OKAFOR + " | On the list");
        return harness.agent.decide(card.card().id(), true).orElseThrow();
    }
}
