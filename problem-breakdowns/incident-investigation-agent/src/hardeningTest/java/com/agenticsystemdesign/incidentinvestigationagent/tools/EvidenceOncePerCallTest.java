package com.agenticsystemdesign.incidentinvestigationagent.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.catalog.HeadStart;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Temporal retries an activity whose worker died after the tool ran: the second attempt runs the same call again.
 * Its evidence is saved once, keyed by the call, and the retry answers with the first attempt's row; the head start
 * (one activity, four lookups) likewise.
 */
class EvidenceOncePerCallTest extends ToolTestSupport {

    @Autowired HeadStart headStart;

    @Test
    void aRetriedToolCallAddsNoEvidence() {
        ToolContext lead = investigate("checkout-timeout");
        ToolCall call = new ToolCall("toolu_retried", "get_errors", "{\"service\":\"checkout-api\"}");

        ToolOutcome first = tools.run(lead, call);
        ToolOutcome retry = tools.run(lead, call); // the activity's second attempt
        assertThat(retry.evidenceSeqs()).isEqualTo(first.evidenceSeqs()).hasSize(1);
        assertThat(retry.content()).isEqualTo(first.content());
        assertThat(evidence.list(lead.investigationId())).hasSize(1);

        // The key is the author's call: a subagent's call that happens to carry the same provider id is its own.
        ToolOutcome other = tools.run(as(lead, lead.investigationId() + "-r1-l1", AuthorKind.SUBAGENT), call);
        assertThat(other.evidenceSeqs()).doesNotContainAnyElementsOf(first.evidenceSeqs());

        String opening = headStart.build(lead, "checkout-api", "checkout 5xx");
        assertThat(headStart.build(lead, "checkout-api", "checkout 5xx")).isEqualTo(opening);
        assertThat(evidence.list(lead.investigationId())).hasSize(2 + 4);
    }
}
