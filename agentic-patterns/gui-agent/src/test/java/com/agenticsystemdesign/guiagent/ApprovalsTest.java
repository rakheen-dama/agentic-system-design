package com.agenticsystemdesign.guiagent;

import static com.agenticsystemdesign.guiagent.Harness.OKAFOR_REQUEST;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guiagent.agent.TaskReply;
import com.agenticsystemdesign.guiagent.agent.TaskReply.Kind;
import com.agenticsystemdesign.guiagent.browser.Verdict;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** A card allows at most one press, and one decision on it wins. The web layer answers 410 for a card it can't find. */
class ApprovalsTest {

    @Test
    void aCardAllowsOnePress() throws InterruptedException {
        ScriptedBrowser twice = cardBrowser();
        Harness harness = Harness.with(twice).presses(2, 10);
        String card = harness.agent.start(OKAFOR_REQUEST, true, null).card().id();

        assertThat(harness.agent.decide(card, true)).map(TaskReply::kind).contains(Kind.DONE);
        assertThat(harness.agent.decide(card, true)).as("used: 410").isEmpty();
        assertThat(twice.presses()).containsExactly("press 2", "press 10");

        ScriptedBrowser declined = cardBrowser();
        Harness no = Harness.with(declined).presses(2, 10);
        String other = no.agent.start(OKAFOR_REQUEST, true, null).card().id();
        assertThat(no.agent.decide(other, false)).map(TaskReply::text).contains("Nothing was pressed.");
        assertThat(declined.presses()).containsExactly("press 2");
        assertThat(declined.closed()).isTrue();

        ScriptedBrowser expired = cardBrowser();
        Harness late = new Harness(name -> expired, Duration.ofMillis(50)).presses(2, 10);
        String gone = late.agent.start(OKAFOR_REQUEST, true, null).card().id();
        for (long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
             !expired.closed() && System.nanoTime() < deadline; ) {
            Thread.sleep(10);
        }
        assertThat(expired.closed()).as("an expired card closes its browser").isTrue();
        assertThat(late.agent.decide(gone, true)).as("expired: 410").isEmpty();
        assertThat(expired.presses()).containsExactly("press 2");
    }

    private static ScriptedBrowser cardBrowser() {
        return new ScriptedBrowser().looks(Pages.today(1), Pages.tomorrow(4),
                        Pages.tomorrow(14, Pages.cancelled(Pages.onTheList(Pages.ROUND), Pages.OKAFOR)))
                .verdicts(Verdict.UNKNOWN, Verdict.PRESSED);
    }
}
