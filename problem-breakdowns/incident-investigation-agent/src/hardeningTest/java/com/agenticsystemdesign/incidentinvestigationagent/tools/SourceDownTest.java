package com.agenticsystemdesign.incidentinvestigationagent.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.catalog.HeadStart;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome.Status;
import com.agenticsystemdesign.incidentinvestigationagent.world.SourceKind;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** H3: a source that is down answers UNAVAILABLE, flagged in its evidence, never an empty result. */
class SourceDownTest extends ToolTestSupport {

    @Autowired HeadStart headStart;

    @Test
    void aSourceThatIsDownAnswersUnavailableNeverEmpty() {
        String realm = "h3-" + now().getEpochSecond(); // its own realm: faults never reach another test's world
        ToolContext lead = investigate("checkout-timeout", realm);
        world.setFault(realm, SourceKind.LOGS, true);

        ToolOutcome down = call(lead, "search_logs", "{\"service\":\"checkout-api\",\"level\":\"ERROR\"}");
        assertThat(down.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(down.content()).startsWith("\"ev-1\" search_logs checkout-api, T-60..T+0: UNAVAILABLE")
                .contains("This is not evidence of no errors").doesNotContain("0 lines");
        Evidence saved = evidence.get(lead.investigationId(), down.evidenceSeqs().getFirst()).orElseThrow();
        assertThat(saved.unavailable()).isTrue();
        assertThat(saved.source()).isEqualTo("logs");

        // The other sources still answer, and the head start says which lookup failed instead of dropping it.
        assertThat(call(lead, "get_errors", "{\"service\":\"checkout-api\"}").status()).isEqualTo(Status.OK);
        world.setFault(realm, SourceKind.CHANGES, true);
        assertThat(headStart.build(lead, "checkout-api", "checkout 5xx"))
                .contains("get_recent_changes checkout-api, inventory, orders, payments, search, T-120..T+0: "
                        + "UNAVAILABLE (changes did not answer)");
        assertThat(evidence.list(lead.investigationId())).filteredOn(Evidence::unavailable)
                .extracting(Evidence::tool).containsExactly("search_logs", "get_recent_changes");

        world.setFault(realm, SourceKind.LOGS, false);
        assertThat(call(lead, "search_logs", "{\"service\":\"checkout-api\"}").status()).isEqualTo(Status.OK);
    }
}
