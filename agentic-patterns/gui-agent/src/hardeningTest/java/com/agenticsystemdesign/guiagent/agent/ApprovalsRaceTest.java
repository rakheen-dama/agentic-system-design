package com.agenticsystemdesign.guiagent.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guiagent.Harness;
import com.agenticsystemdesign.guiagent.Pages;
import com.agenticsystemdesign.guiagent.ScriptedBrowser;
import com.agenticsystemdesign.guiagent.browser.Verdict;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import org.junit.jupiter.api.Test;

/** Two people approve one card at the same moment: one of them wins, and the button is pressed once. */
class ApprovalsRaceTest {

    @Test
    void twoApprovalsOfOneCardPressOnce() throws Exception {
        for (int round = 0; round < 1_000; round++) {
            ScriptedBrowser browser = new ScriptedBrowser().looks(Pages.today(1), Pages.tomorrow(4),
                            Pages.tomorrow(14, Pages.cancelled(Pages.onTheList(Pages.ROUND), Pages.OKAFOR)))
                    .verdicts(Verdict.UNKNOWN, Verdict.PRESSED);
            Harness harness = Harness.with(browser).presses(2, 10);
            String card = harness.agent.start(Harness.OKAFOR_REQUEST, true, null).card().id();
            CyclicBarrier together = new CyclicBarrier(2);
            List<CompletableFuture<Optional<TaskReply>>> both = new ArrayList<>();
            for (int person = 0; person < 2; person++) {
                both.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        together.await();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                    return harness.agent.decide(card, true);
                }));
            }
            long winners = both.stream().map(CompletableFuture::join).filter(Optional::isPresent).count();
            assertThat(winners).as("round " + round).isEqualTo(1);
            assertThat(browser.presses()).as("round " + round).containsExactly("press 2", "press 10");
        }
    }
}
