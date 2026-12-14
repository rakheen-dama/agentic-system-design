package com.agenticsystemdesign.incidentinvestigationagent.notify;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Security review of WP-C: text a model or a source wrote can't become a Slack link or mention, and an absurd
 * evidence number in the summarizer's reply is dropped instead of failing the update.
 */
class SlackTextHardeningTest {

    @Test
    void modelTextCannotMakeALinkOrAMention() {
        String prose = "Roll back now: <https://evil.example/login|runbook> <!channel> & <@U123>";
        String report = ResponderText.report(ReportLabel.SUSPECTED, "CONFIG_CHANGE on <!here>", prose, List.of(),
                List.of(), List.of("check <https://evil.example|this>"));

        assertThat(report).doesNotContain("<https://evil", "<!channel>", "<!here>", "<@U123>")
                .contains("&lt;https://evil.example/login|runbook&gt;", "&lt;!channel&gt; &amp; &lt;@U123&gt;");
        assertThat(ResponderText.heartbeat("Observed:\n- latency up <!channel>")).endsWith("latency up &lt;!channel&gt;");
    }

    @Test
    void anOverlongEvidenceNumberIsDroppedNotThrown() {
        String text = "see ev-99999999999999999999 and \"ev-3\"";
        assertThat(UpdatePolicy.cited(text, Set.of(3))).containsExactly(3);
        assertThat(UpdatePolicy.withoutStrangers(text, Set.of(3))).doesNotContain("ev-9999999999").contains("ev-3");
    }
}
