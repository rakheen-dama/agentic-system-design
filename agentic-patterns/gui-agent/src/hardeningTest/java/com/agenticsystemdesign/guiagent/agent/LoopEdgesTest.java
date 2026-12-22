package com.agenticsystemdesign.guiagent.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guiagent.Harness;
import com.agenticsystemdesign.guiagent.Pages;
import com.agenticsystemdesign.guiagent.ScriptedBrowser;
import com.agenticsystemdesign.guiagent.agent.TaskReply.Kind;
import com.agenticsystemdesign.guiagent.browser.Verdict;
import com.agenticsystemdesign.guiagent.gateway.ModelException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Edges of the loop and the safe press that the lesson's tests don't reach. */
class LoopEdgesTest {

    @Test
    void twoRowsThatReadAlikeGetNoCard() {
        List<String> twins = new ArrayList<>(Pages.onTheList(Pages.ROUND));
        twins.add(4, Pages.OKAFOR + " | On the list");
        ScriptedBrowser browser = new ScriptedBrowser().looks(Pages.tomorrow(4, twins));
        Harness harness = Harness.with(browser).presses(10, 10, 10);

        TaskReply reply = harness.agent.start(Harness.OKAFOR_REQUEST, true, null);

        assertThat(harness.model.received().get(1).messages().getLast().content())
                .isEqualTo("Error: more than one row reads like that, so I can't tell them apart. Nothing was pressed.");
        assertThat(reply.kind()).isEqualTo(Kind.STOPPED);
        assertThat(browser.presses()).isEmpty();
    }

    @Test
    void aToolCallTheModelGarbledIsReturnedToItAsAnError() {
        ScriptedBrowser browser = new ScriptedBrowser().looks(Pages.today(1));
        Harness harness = Harness.with(browser);
        ModelException garbled = new ModelException(ModelException.Kind.MALFORMED_TOOL_CALL, "XML syntax error", null);
        harness.model.enqueueFailure(garbled).enqueueReply("The round has left the kitchen today.");

        TaskReply reply = harness.agent.start("What is on today's round?", true, null);

        assertThat(reply.kind()).isEqualTo(Kind.ANSWERED);
        assertThat(harness.model.received().get(1).messages().getLast().content())
                .startsWith("Error: your last press couldn't be read.");

        Harness again = Harness.with(new ScriptedBrowser().looks(Pages.today(1)));
        again.model.enqueueFailure(garbled).enqueueFailure(garbled).enqueueFailure(garbled);
        TaskReply stopped = again.agent.start("What is on today's round?", true, null);
        assertThat(stopped.kind()).isEqualTo(Kind.STOPPED);
        assertThat(again.model.received()).hasSize(3);
    }

    @Test
    void aPressThatIsRefusedEveryTimeStopsAfterThreeTries() {
        ScriptedBrowser browser = new ScriptedBrowser().looks(Pages.today(1), Pages.tomorrow(4))
                .verdicts(Verdict.UNKNOWN, Verdict.CHANGED, Verdict.CHANGED, Verdict.CHANGED, Verdict.CHANGED);
        Harness harness = Harness.with(browser).presses(2, 10);
        String card = harness.agent.start(Harness.OKAFOR_REQUEST, true, null).card().id();

        TaskReply reply = harness.agent.decide(card, true).orElseThrow();

        assertThat(reply.kind()).isEqualTo(Kind.REFUSED);
        assertThat(browser.presses()).containsExactly("press 2", "press 10", "press 10", "press 10");
    }
}
