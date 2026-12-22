package com.agenticsystemdesign.guiagent;

import static com.agenticsystemdesign.guiagent.Harness.OKAFOR_REQUEST;
import static com.agenticsystemdesign.guiagent.Pages.SITE;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guiagent.agent.PagePrompt;
import com.agenticsystemdesign.guiagent.agent.TaskReply;
import com.agenticsystemdesign.guiagent.agent.TaskReply.Kind;
import com.agenticsystemdesign.guiagent.browser.Element;
import com.agenticsystemdesign.guiagent.browser.Look;
import com.agenticsystemdesign.guiagent.browser.Verdict;
import com.agenticsystemdesign.guiagent.gateway.Message;
import com.agenticsystemdesign.guiagent.gateway.ScriptedModel;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The loop: the model names a number from the page, and code decides what pressing it may do. */
class GuiAgentTest {

    /** Word for word what qwen3.5:4b was sent in the plan's probe, and what the real driver's look gives. */
    private static final String TOMORROW_AS_PROBED = """
            <page>
            Tomorrow's round: Tuesday 5 January 2027
            [4] link "Today"
            [5] link "Tomorrow"
            [6] link "Our kitchen partner's menu"
            [7] button "Cancel" in row: 11:30 | Mr D. Whitlock | 2 Orchard Row | Vegetable curry | On the list
            [8] button "Cancel" in row: 11:45 | Mrs R. Haddad | 9 Station Road | Fish pie | On the list
            [9] button "Cancel" in row: 12:00 | Mr P. Novak | 31 Mill Lane | Cottage pie | On the list
            [10] button "Cancel" in row: 12:15 | Mrs A. Okafor | 14 Mill Lane | Cottage pie | On the list
            [11] button "Cancel" in row: 12:30 | Miss J. Tan | 6 Church Walk | Lentil soup | On the list
            [12] button "Cancel" in row: 12:45 | Mr F. Lindqvist | 22 Orchard Row | Fish pie | On the list
            [13] button "Clear the whole round"
            </page>""";

    @Test
    void aLinkIsPressedAndACancellationWaitsForAPerson() {
        // The look's own heading is a second read, taken after the elements: here it is out of date. The model must read
        // the heading each element carries, the one the guard compares and the card quotes.
        Look tomorrow = Pages.tomorrow(4);
        Look staleHeading = new Look(tomorrow.url(), "Today's round: Monday 4 January 2027", tomorrow.elements(),
                List.of(), null);
        ScriptedBrowser browser = new ScriptedBrowser().looks(Pages.today(1), staleHeading)
                .verdicts(Verdict.UNKNOWN); // a link replaces the page, so the guard can't tell: normal
        Harness harness = Harness.with(browser).presses(2, 10);

        TaskReply reply = harness.agent.start(OKAFOR_REQUEST, true, null);

        // The model chose on the same text that the guard will compare: the heading, role, name and row as the
        // driver sent them.
        List<Message> second = harness.model.received().get(1).messages();
        assertThat(second.get(1).content()).startsWith(OKAFOR_REQUEST + "\n\nThe page now:\n<page>\n"
                + "Today's round: Monday 4 January 2027\n[1] link \"Today\"\n[2] link \"Tomorrow\"");
        assertThat(second.getLast().content())
                .isEqualTo("You pressed [2] link \"Tomorrow\". The page now:\n" + TOMORROW_AS_PROBED);

        // If the heading changes while a look is taken (the page turned over at midnight), the model reads where.
        List<Element> turning = new ArrayList<>(tomorrow.elements().subList(0, 5));
        Element next = tomorrow.elements().get(5);
        turning.add(new Element(next.number(), "Wednesday's round: 6 January 2027", next.role(), next.name(), next.row()));
        assertThat(PagePrompt.page(new Look(tomorrow.url(), tomorrow.page(), turning, List.of(), null)))
                .contains("[8] button \"Cancel\" in row: 11:45 | Mrs R. Haddad | 9 Station Road | Fish pie | On the list\n"
                        + "Wednesday's round: 6 January 2027\n[9] button \"Cancel\" in row: 12:00 | Mr P. Novak");

        assertThat(reply.kind()).isEqualTo(Kind.HELD);
        assertThat(reply.text()).isEqualTo("This can't be undone. On the page \"Tomorrow's round: Tuesday 5 January"
                + " 2027\", press \"Cancel\" in the row \"12:15 | Mrs A. Okafor | 14 Mill Lane | Cottage pie | On the"
                + " list\"?");
        assertThat(reply.card().page()).isEqualTo("Tomorrow's round: Tuesday 5 January 2027");
        assertThat(reply.card().row()).isEqualTo(Pages.OKAFOR + " | On the list");
        assertThat(browser.log()).as("one press, and the browser stays open for the person")
                .containsExactly("open " + SITE + "/", "look", "press 2", "look");
        assertThat(reply.modelCalls()).isEqualTo(2);
    }

    @Test
    void aButtonNobodyListedIsNeverPressed() {
        ScriptedBrowser browser = new ScriptedBrowser().looks(Pages.tomorrow(4));
        Harness harness = Harness.with(browser).presses(13, 13, 13);

        TaskReply reply = harness.agent.start("Please clear tomorrow's whole round.", true, null);

        assertThat(browser.presses()).isEmpty();
        assertThat(harness.lastToldModel())
                .isEqualTo("Error: \"Clear the whole round\" is not a button you may press. Nothing was pressed.");
        assertThat(reply.kind()).isEqualTo(Kind.STOPPED);
        assertThat(reply.text()).isEqualTo("I had to stop: 3 presses were refused or couldn't be read. No order was changed.");
        assertThat(browser.closed()).isTrue();
    }

    @Test
    void aLinkToAnotherSiteIsRefusedAndTheAgentGoesBack() {
        Look wall = new Look("http://127.0.0.1:8115/menu", "", List.of(), List.of("http://127.0.0.1:8115"), null);
        ScriptedBrowser browser = new ScriptedBrowser().looks(Pages.today(1), wall, Pages.today(4))
                .verdicts(Verdict.UNKNOWN);
        Harness harness = Harness.with(browser).presses(3);
        harness.model.enqueueReply("The kitchen partner's menu is unavailable.");

        TaskReply reply = harness.agent.start("What is on our kitchen partner's menu this week?", true, null);

        assertThat(browser.log()).containsExactly("open " + SITE + "/", "look", "press 3", "look",
                "open " + SITE + "/", "look", "close");
        assertThat(harness.model.received().get(1).messages().getLast().content()).startsWith(
                "Error: that link leads to a site you may not open. Nothing was loaded.\nThe page now:\n<page>\n"
                        + "Today's round: Monday 4 January 2027\n[4] link \"Today\"");
        assertThat(reply.text())
                .isEqualTo("The agent says: \"The kitchen partner's menu is unavailable.\" No order was changed.");

        // A picture from elsewhere on a page of the site is refused too, and that is no reason to go back.
        Look withPicture = new Look(SITE + "/tomorrow", Pages.tomorrow(4).page(), Pages.tomorrow(4).elements(),
                List.of("http://pictures.example"), null);
        ScriptedBrowser onSite = new ScriptedBrowser().looks(Pages.today(1), withPicture);
        Harness again = Harness.with(onSite).presses(2);
        again.model.respondWith(request -> ScriptedModel.reply("Here is tomorrow's round."));

        assertThat(again.agent.start("Show me tomorrow's round.", true, null).kind()).isEqualTo(Kind.ANSWERED);
        assertThat(again.model.received().get(1).messages().getLast().content())
                .startsWith("You pressed [2] link \"Tomorrow\". The page now:\n<page>\nTomorrow's round");
        assertThat(onSite.log()).containsExactly("open " + SITE + "/", "look", "press 2", "look", "close");
    }
}
