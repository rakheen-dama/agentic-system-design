package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Recorded;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Temporal retries a {@code records} activity whose worker died after the insert committed: the second attempt runs
 * the same call again. A finding or a proposal is saved once, keyed by the call, and the retry answers with the first
 * attempt's seq (no inflated findings version, no proposal left without a verdict).
 */
class RecordedOncePerCallTest extends ToolTestSupport {

    @Autowired InvestigationActivities activities;

    @Test
    void aRetriedRecordFindingOrConcludeSavesOneRow() {
        ToolContext lead = investigate("checkout-timeout");
        String inv = lead.investigationId();
        String ev = Evidence.ref(call(lead, "get_recent_changes",
                "{\"service\":\"checkout-api\",\"from_min\":-60,\"to_min\":0}").evidenceSeqs()
                .getFirst());

        ToolCall finding = new ToolCall("toolu_finding", "record_finding", """
                {"statement":"C-311 cut the payments timeout","kind":"OBSERVED","evidence_ids":["%s"]}""".formatted(ev));
        ToolOutcome first = activities.recordFinding(inv, "lead", finding);
        ToolOutcome retry = activities.recordFinding(inv, "lead", finding); // the activity's second attempt
        assertThat(retry.content()).isEqualTo(first.content()).contains("Recorded finding 1");
        assertThat(rows("findings", inv)).isEqualTo(1);
        // The key is the author's call: a subagent's call that happens to carry the same provider id is its own.
        assertThat(activities.recordFinding(inv, inv + "-r1-l1", finding).content()).contains("Recorded finding 2");

        ToolCall conclude = new ToolCall("toolu_conclude", "conclude", Scripts.conclude("CONFIG_CHANGE",
                "checkout-api", "C-311", "C-311 cut the payments client timeout.", ev));
        Recorded proposal = activities.conclude(inv, "lead", conclude);
        assertThat(activities.conclude(inv, "lead", conclude).seq()).isEqualTo(proposal.seq()).isEqualTo(1);
        assertThat(rows("proposals", inv)).isEqualTo(1);
    }

    private int rows(String table, String inv) {
        return jdbc.sql("select count(*) from " + table + " where investigation_id = :i").param("i", inv)
                .query(Integer.class).single();
    }
}
