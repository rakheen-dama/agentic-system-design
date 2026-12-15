package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolTestSupport;
import com.agenticsystemdesign.incidentinvestigationagent.verify.Verdict;
import com.agenticsystemdesign.incidentinvestigationagent.verify.VerdictKind;
import com.agenticsystemdesign.incidentinvestigationagent.verify.VerifyActivities;
import com.agenticsystemdesign.incidentinvestigationagent.world.SourceKind;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A cited change that isn't in the change history is CONTRADICTED by the timeline, whether the metrics answer or not:
 * "no such change" is decided before the onset is measured, so metrics being down can't turn it into UNRESOLVED (and,
 * with the verifier off, into a SUSPECTED report of a change that never happened).
 */
class MissingChangeTest extends ToolTestSupport {

    @Autowired InvestigationActivities activities;
    @Autowired VerifyActivities verify;

    @Test
    void aChangeThatDoesNotExistIsContradictedEvenWithMetricsDown() {
        String realm = "h-missing-" + now().getEpochSecond(); // its own realm: the fault never reaches another test
        ToolContext lead = investigate("checkout-timeout", realm);
        String inv = lead.investigationId();
        String ev = Evidence.ref(call(lead, "get_recent_changes",
                "{\"service\":\"checkout-api\",\"from_min\":-60,\"to_min\":0}").evidenceSeqs().getFirst());
        world.setFault(realm, SourceKind.METRICS, true);

        int invented = activities.conclude(inv, "lead", new ToolCall("toolu_c1", "conclude", Scripts.conclude(
                "CONFIG_CHANGE", "checkout-api", "C-999", "C-999 cut the payments timeout.", ev))).seq();
        Verdict missing = verify.timeline(inv, invented);
        assertThat(missing.verdict()).isEqualTo(VerdictKind.CONTRADICTED);
        assertThat(missing.reason()).isEqualTo("the change history has no change C-999");
        Evidence measured = evidence.get(inv, missing.evidenceSeqs().getFirst()).orElseThrow();
        assertThat(measured.source()).isEqualTo("changes");
        assertThat(measured.headline()).isEqualTo("C-999 is not in the change history");

        // A change that exists still needs the metrics: with them down, the timeline can't tell.
        int real = activities.conclude(inv, "lead", new ToolCall("toolu_c2", "conclude", Scripts.conclude(
                "CONFIG_CHANGE", "checkout-api", "C-311", "C-311 cut the payments timeout.", ev))).seq();
        assertThat(verify.timeline(inv, real).verdict()).isEqualTo(VerdictKind.UNRESOLVED);
    }
}
