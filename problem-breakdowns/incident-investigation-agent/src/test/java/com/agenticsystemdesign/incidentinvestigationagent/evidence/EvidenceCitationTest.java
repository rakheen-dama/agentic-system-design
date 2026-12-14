package com.agenticsystemdesign.incidentinvestigationagent.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.incidentinvestigationagent.investigation.CauseKind;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationActivities;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.ProposalDraft;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome.Status;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolTestSupport;
import java.util.List;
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
        int proposal = activities.saveProposal(draft(checkout, List.of(1)));
        assertThat(jdbc.sql("""
                        select evidence_seq from proposal_evidence where investigation_id = :i and proposal_seq = :p""")
                .param("i", checkout.investigationId()).param("p", proposal).query(Integer.class).list())
                .containsExactly(1);

        // Citing ev-2, which only the other investigation has, or an id nobody has: refused before the insert,
        // naming what's missing so the model can fix it...
        assertThatThrownBy(() -> activities.saveProposal(draft(checkout, List.of(1, 2))))
                .isInstanceOf(UnknownEvidenceException.class).hasMessageContaining("[ev-2]");
        assertThatThrownBy(() -> activities.saveProposal(draft(checkout, List.of(99))))
                .isInstanceOf(UnknownEvidenceException.class).hasMessageContaining("[ev-99]");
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

    private static ProposalDraft draft(ToolContext ctx, List<Integer> evidence) {
        return new ProposalDraft(ctx.investigationId(), "lead", CauseKind.CONFIG_CHANGE, "checkout-api", "C-311",
                "The payments client timeout was cut below payments' latency.", evidence, List.of());
    }
}
