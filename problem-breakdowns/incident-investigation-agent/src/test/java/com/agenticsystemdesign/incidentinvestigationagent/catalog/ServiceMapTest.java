package com.agenticsystemdesign.incidentinvestigationagent.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome.Status;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolTestSupport;
import com.agenticsystemdesign.incidentinvestigationagent.world.SourceKind;
import java.sql.Timestamp;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** C3: the head start an on-call engineer has, then the agent following the graph from checkout to payments. */
class ServiceMapTest extends ToolTestSupport {

    private static final String ALERT = "checkout-api 5xx ratio 38% over 5 min (SLO 1%): POST /api/checkout/submit";

    @Autowired HeadStart headStart;

    @Test
    void theInvestigationStartsFromTheServiceMapAndFollowsADependency() {
        ToolContext lead = investigate("checkout-timeout");
        long note = confirmedNoteFromAnEarlierIncident(lead);
        try {
            // Before the lead's first step: the alerting service's names, its dependencies, recent changes to it and
            // to them, and a note from a confirmed past incident, labelled as a hint. Each lookup is evidence.
            String block = headStart.build(lead, "checkout-api", ALERT);
            assertThat(block)
                    .contains("\"ev-1\" get_service_context checkout-api", "error tracker project storefront",
                            "stream checkout", "repo commerce-backend", "metrics for query_metrics: ",
                            "http_error_ratio")
                    .contains("\"ev-2\" get_dependencies checkout-api", "payments (CALLS)", "can miss an edge")
                    .contains("\"ev-3\" get_recent_changes checkout-api, inventory, orders, payments, search, "
                            + "T-120..T+0", "C-311 CONFIG checkout-api T-7", "D-87 DEPLOY inventory T-31")
                    .contains("\"ev-4\" hints from past incidents: check before trusting (1 note for checkout-api)",
                            "<untrusted source=\"notes\">")
                    .doesNotContain("F-12"); // notifications isn't a dependency of checkout-api
            assertThat(evidence.list(lead.investigationId())).extracting(Evidence::author).containsOnly("harness");
            assertThat(evidence.list(lead.investigationId())).extracting(Evidence::tool).containsExactly(
                    "get_service_context", "get_dependencies", "get_recent_changes", "find_notes");
        } finally {
            jdbc.sql("delete from notes where id = :id").param("id", note).update();
        }

        // The model names services by catalog id only; the harness maps checkout-api to Sentry project storefront.
        ToolOutcome wrong = call(lead, "get_errors", "{\"service\":\"storefront\"}");
        assertThat(wrong.status()).isEqualTo(Status.INVALID);
        assertThat(wrong.content()).contains("'service' must be one of: checkout-api", "(got 'storefront')");
        assertThat(wrong.evidenceSeqs()).isEmpty();
        ToolOutcome errors = call(lead, "get_errors", "{\"service\":\"Checkout-API\"}");
        assertThat(errors.status()).isEqualTo(Status.OK);
        assertThat(errors.content()).contains("project storefront", "top SocketTimeoutException");
        assertThat(evidence.get(lead.investigationId(), errors.evidenceSeqs().getFirst()).orElseThrow().queryJson())
                .contains("\"project\": \"storefront\"");

        // Following the graph: payments is a dependency; from its side it is healthy (p50 flat at ~420 ms), which
        // is what makes a 250 ms client timeout fail. Checkout's own error ratio changed at T-6.
        assertThat(call(lead, "get_dependencies", "{\"service\":\"checkout-api\"}").content())
                .contains("payments (CALLS)");
        ToolOutcome latency = call(lead, "query_metrics",
                "{\"service\":\"payments\",\"metric\":\"http_p50_latency_ms\"}");
        assertThat(latency.status()).isEqualTo(Status.OK);
        assertThat(latency.content()).containsPattern("payments http_p50_latency_ms, T-60..T\\+0: 4[0-3]\\d -> "
                + "4[0-3]\\d, no sustained change");
        assertThat(call(lead, "query_metrics", "{\"service\":\"checkout-api\",\"metric\":\"HTTP_Error_Ratio\"}")
                .content()).containsPattern("checkout-api http_error_ratio, T-60..T\\+0: 0\\.00\\d+ -> 0\\.[34]\\d*, "
                        + "changed at T-6");

        // Which metrics exist depends on the service (the head start listed checkout-api's). A metric it doesn't
        // export, here orders-db's WAL size, is the model's to repair, with the list, never a "no samples" that reads
        // like a quiet metric. It is checked before any source is read: with metrics down the answer is still
        // INVALID, not UNAVAILABLE, and nothing is saved as evidence.
        int saved = evidence.list(lead.investigationId()).size();
        world.setFault(lead.realm().id(), SourceKind.METRICS, true);
        try {
            ToolOutcome otherServices = call(lead, "query_metrics",
                    "{\"service\":\"checkout-api\",\"metric\":\"wal_size_gb\"}");
            assertThat(otherServices.status()).isEqualTo(Status.INVALID);
            assertThat(otherServices.content()).contains("'metric' must be one of checkout-api's metrics: ",
                    "http_error_ratio", "(got 'wal_size_gb')");
            assertThat(otherServices.evidenceSeqs()).isEmpty();
        } finally {
            world.setFault(lead.realm().id(), SourceKind.METRICS, false);
        }
        assertThat(evidence.list(lead.investigationId())).hasSize(saved);
    }

    /** What the notes job writes after a responder confirms a cause: a note tied to that confirmation. */
    private long confirmedNoteFromAnEarlierIncident(ToolContext current) {
        ToolContext earlier = openInvestigation("checkout-api", now().minus(Duration.ofDays(3)), current.realm());
        jdbc.sql("""
                        insert into confirmations (investigation_id, cause_kind, service, statement, confirmed_by)
                        values (:i, 'CONFIG_CHANGE', 'checkout-api', 'payments client timeout too low', 'priya')""")
                .param("i", earlier.investigationId()).update();
        return jdbc.sql("""
                        insert into notes (service, symptoms, query_hint, explanation, investigation_id, created_at)
                        values ('checkout-api', 'checkout 5xx with payments read timeouts',
                                'query_metrics payments http_p50_latency_ms',
                                'a client timeout set below payments latency', :i, :at)
                        returning id""")
                .param("i", earlier.investigationId()).param("at", Timestamp.from(now().minus(Duration.ofDays(2))))
                .query(Long.class).single();
    }
}
