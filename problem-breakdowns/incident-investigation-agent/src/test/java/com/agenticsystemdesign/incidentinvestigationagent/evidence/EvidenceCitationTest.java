package com.agenticsystemdesign.incidentinvestigationagent.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationActivities;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Recorded;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome.Status;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/** C5: evidence ids are this investigation's own; a conclusion can't cite anything else, by key. */
class EvidenceCitationTest extends ToolTestSupport {

    @Autowired InvestigationActivities activities;

    @Test
    void aConclusionCanCiteOnlyThisInvestigationsEvidence() {
        ToolContext checkout = investigate("checkout-timeout");
        ToolContext other = openInvestigation("checkout-api", checkout.alertAt(), checkout.realm());
        assertThat(call(checkout, "get_errors", "{\"service\":\"checkout-api\"}").evidenceSeqs()).containsExactly(1);
        assertThat(call(other, "get_dependencies", "{\"service\":\"checkout-api\"}").evidenceSeqs())
                .containsExactly(1);
        assertThat(call(other, "get_recent_changes", "{\"service\":\"checkout-api\"}").evidenceSeqs())
                .containsExactly(2);

        // Citing its own evidence: saved, with the citation as a row.
        Recorded saved = activities.conclude(checkout.investigationId(), "lead", conclude("\"ev-1\""));
        assertThat(saved.saved()).isTrue();
        int proposal = saved.seq();
        assertThat(jdbc.sql("""
                        select evidence_seq from proposal_evidence where investigation_id = :i and proposal_seq = :p""")
                .param("i", checkout.investigationId()).param("p", proposal).query(Integer.class).list())
                .containsExactly(1);

        // Citing ev-2, which only the other investigation has, or an id nobody has: refused before the insert,
        // naming what's missing so the model can fix it (INVALID counts toward the repair limit)...
        Recorded foreignCite = activities.conclude(checkout.investigationId(), "lead", conclude("\"ev-1\", \"ev-2\""));
        assertThat(foreignCite.saved()).isFalse();
        assertThat(foreignCite.outcome().status()).isEqualTo(Status.INVALID);
        assertThat(foreignCite.outcome().content()).contains("[ev-2]");
        assertThat(activities.conclude(checkout.investigationId(), "lead", conclude("\"ev-99\"")).outcome().content())
                .contains("[ev-99]");
        // ...and by the composite foreign key underneath, should anything skip the check.
        assertThatThrownBy(() -> jdbc.sql("""
                        insert into proposal_evidence (investigation_id, proposal_seq, evidence_seq)
                        values (:i, :p, 2)""")
                .param("i", checkout.investigationId()).param("p", proposal).update())
                .isInstanceOf(DataIntegrityViolationException.class);

        // get_evidence reads this investigation's results only: ev-2 exists, but not here.
        ToolOutcome foreign = call(checkout, "get_evidence", "{\"evidence_id\":\"ev-2\"}");
        assertThat(foreign.status()).isEqualTo(Status.INVALID);
        assertThat(foreign.content()).contains("'ev-2' is not evidence of this investigation");
        assertThat(call(other, "get_evidence", "{\"evidence_id\":\"ev-2\"}").content())
                .startsWith("\"ev-2\" get_recent_changes checkout-api");
    }

    private static ToolCall conclude(String evidenceIds) {
        return new ToolCall("call-1", "conclude", """
                {"cause_kind":"CONFIG_CHANGE","service":"checkout-api","change_id":"C-311",
                 "statement":"The payments client timeout was cut below payments' latency.",
                 "evidence_ids":[%s],"unresolved":[]}""".formatted(evidenceIds));
    }
}
