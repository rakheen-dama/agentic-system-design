package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.conclude;
import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.lastEvidence;
import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.lastToolResult;
import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.text;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelRequest;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ScriptedModel;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Compaction is a view: old results are masked behind their evidence ids, the typed state record stands in. */
@TestPropertySource(properties = {"agent.context.context-window=32768", "agent.context.compact-at=4500",
        "agent.context.compact-to=3500"}) // compaction well inside a roomy window
class CompactionTest extends IncidentTestSupport {

    private static final String RULED_OUT = "Payments is not the cause: its own error ratio stayed at baseline";
    private static final Pattern MASKED = Pattern.compile("\\[ev-(\\d+) masked: ");
    private static final List<String> SERIES = List.of("http_error_ratio", "http_requests_per_sec",
            "http_p99_latency_ms", "http_p50_latency_ms");

    @Test
    void compactionKeepsWhatWasRuledOutAndEvidenceStaysRetrievable() throws Exception {
        AtomicReference<String> changes = new AtomicReference<>();
        AtomicReference<ModelRequest> compacted = new AtomicReference<>();
        AtomicReference<String> masked = new AtomicReference<>();
        AtomicReference<String> reloaded = new AtomicReference<>();
        var lead = model.on(Role.LEAD)
                .calls("get_recent_changes", "{\"from_min\":-60,\"to_min\":0}")
                .answers(r -> {
                    changes.set(lastEvidence(r));
                    return ScriptedModel.toolCalls(model.call("record_finding", """
                            {"statement":"%s","kind":"RULED_OUT","evidence_ids":["%s"]}"""
                            .formatted(RULED_OUT, changes.get())));
                });
        for (String service : List.of("checkout-api", "payments", "orders")) { // three turns of four large results
            lead.calls(SERIES.stream().map(series -> model.call("query_metrics",
                    "{\"service\":\"%s\",\"metric\":\"%s\",\"from_min\":-60,\"to_min\":0}".formatted(service, series)))
                    .toArray(ToolCall[]::new));
        }
        lead.answers(r -> {
                    compacted.set(r);
                    Matcher m = MASKED.matcher(text(r));
                    masked.set(m.find() ? "ev-" + m.group(1) : "none");
                    return ScriptedModel.toolCalls(model.call("get_evidence",
                            "{\"evidence_id\":\"%s\"}".formatted(masked.get())));
                })
                .answers(r -> {
                    reloaded.set(lastToolResult(r));
                    return ScriptedModel.toolCalls(model.call("conclude", conclude("CONFIG_CHANGE", "checkout-api",
                            "C-311", "C-311 cut the payments client timeout.", changes.get())));
                });

        String inv = postAlert(startIncident("checkout-timeout"));
        awaitStatus(inv, InvestigationStatus.REPORTED);

        // The compacted view: the stable prefix untouched, old results masked behind their ids, and the state record,
        // built from typed findings, still saying what was ruled out.
        String view = text(compacted.get());
        assertThat(masked.get()).startsWith("ev-");
        assertThat(view).contains("[" + masked.get() + " masked: ", "get_evidence(\"" + masked.get() + "\") to reload",
                "Working state", "Ruled out:\n- " + RULED_OUT);
        var first = model.received(Role.LEAD).getFirst().request().messages();
        assertThat(compacted.get().messages().subList(0, 2)).isEqualTo(first.subList(0, 2));
        assertThat(jdbc.sql("select count(*) from trace where investigation_id = :i and kind = 'compaction'")
                .param("i", inv).query(Integer.class).single()).isPositive();

        // Nothing was lost: the evidence row and the saved turn still hold the full result, and get_evidence reloads it.
        int seq = Integer.parseInt(masked.get().substring(3));
        String body = jdbc.sql("select body from evidence where investigation_id = :i and seq = :s")
                .param("i", inv).param("s", seq).query(String.class).single();
        String slice = body.substring(0, Math.min(60, body.length()));
        assertThat(reloaded.get()).contains(slice);
        assertThat(jdbc.sql("""
                        select body->>'content' from turns where investigation_id = :i and author = 'lead'
                          and kind = 'TOOL' and body->'evidence' @> cast(:s as jsonb)""")
                .param("i", inv).param("s", "[" + seq + "]").query(String.class).list())
                .anySatisfy(content -> assertThat(content).contains(slice));
    }
}
