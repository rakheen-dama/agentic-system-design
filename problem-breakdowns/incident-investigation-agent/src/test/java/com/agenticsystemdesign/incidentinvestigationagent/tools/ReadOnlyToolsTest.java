package com.agenticsystemdesign.incidentinvestigationagent.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolDefinition;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome.Status;
import com.agenticsystemdesign.incidentinvestigationagent.world.CredentialRefusedException;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldCredentials;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** C2: the agent reads metrics, errors, logs, changes, code and the catalog; nothing it holds can change production. */
class ReadOnlyToolsTest extends ToolTestSupport {

    @Autowired ToolCatalog catalog;
    @Autowired WorldCredentials credentials;

    @Test
    void theAgentReadsEverySourceButCannotChangeProduction() {
        ToolContext lead = investigate("checkout-timeout");

        // Every read tool answers, and every answer is saved as evidence before the model sees it: the content
        // quotes the evidence id the harness wrote.
        Map<String, String> calls = new LinkedHashMap<>();
        calls.put("query_metrics", "{\"service\":\"checkout-api\",\"metric\":\"http_error_ratio\"}");
        calls.put("get_errors", "{\"service\":\"checkout-api\"}");
        calls.put("search_logs", "{\"service\":\"checkout-api\",\"level\":\"error\",\"from_min\":\"-30\"}");
        calls.put("get_recent_changes", "{\"service\":\"checkout-api\",\"from_min\":-120}");
        calls.put("get_commit_diff", "{\"change_id\":\"C-311\"}");
        calls.put("get_service_context", "{\"service\":\"checkout-api\"}");
        calls.put("get_dependencies", "{\"service\":\"checkout-api\"}");
        String logs = null;
        for (var c : calls.entrySet()) {
            ToolOutcome o = call(lead, c.getKey(), c.getValue());
            assertThat(o.status()).as(c.getKey() + ": " + o.content()).isEqualTo(Status.OK);
            assertThat(o.evidenceSeqs()).hasSize(1);
            assertThat(o.content()).startsWith("\"ev-" + o.evidenceSeqs().getFirst() + "\" " + c.getKey());
            logs = c.getKey().equals("search_logs") ? o.content() : logs;
        }
        Matcher group = Pattern.compile("\"(lg-[0-9a-f]{6})\"").matcher(logs);
        assertThat(group.find()).isTrue();
        ToolOutcome lines = call(lead, "get_log_group", "{\"group_id\":\"" + group.group(1) + "\"}");
        assertThat(lines.status()).isEqualTo(Status.OK);
        assertThat(lines.content()).contains("get_log_group " + group.group(1)).contains("<untrusted source=\"logs\">");
        // get_evidence returns an earlier result exactly as the model first saw it, and writes nothing new.
        ToolOutcome first = call(lead, "get_evidence", "{\"evidence_id\":\"ev-1\"}");
        assertThat(first.status()).isEqualTo(Status.OK);
        assertThat(first.content()).startsWith("\"ev-1\" query_metrics checkout-api http_error_ratio");
        assertThat(first.evidenceSeqs()).isEmpty();
        assertThat(evidence.list(lead.investigationId())).hasSize(8).extracting(Evidence::author).containsOnly("lead");
        assertThat(evidence.get(lead.investigationId(), 5).orElseThrow().body())
                .contains("<untrusted source=\"code\">").contains("+    timeout-ms: 250");

        // No author is offered a tool that writes: every author kind gets the same read tools, in a stable order.
        for (AuthorKind kind : AuthorKind.values()) {
            assertThat(catalog.readTools(kind)).extracting(ToolDefinition::name)
                    .containsExactlyElementsOf(ToolGate.READ_TOOLS)
                    .allMatch(n -> n.startsWith("get_") || n.startsWith("query_") || n.startsWith("search_"));
        }
        assertThat(catalog.readTools(AuthorKind.LEAD)).isEqualTo(catalog.readTools(AuthorKind.LEAD));

        // Deny by default: a control tool (the loop's, not the runner's) or a made-up one is refused, saving nothing.
        for (AuthorKind kind : AuthorKind.values()) {
            for (String tool : new String[] {"conclude", "record_finding", "rollback_change"}) {
                ToolOutcome refused = call(as(lead, kind.name().toLowerCase(), kind), tool, "{}");
                assertThat(refused.status()).isEqualTo(Status.REFUSED);
                assertThat(refused.content()).contains("not a read tool you can call").contains("search_logs");
            }
        }
        assertThat(evidence.list(lead.investigationId())).hasSize(8);

        // Below the tools, the worker's credential is read-only: the source systems refuse it a rollback. Only an
        // operator's OPERATE credential (never in the worker's config) can change production.
        assertThatThrownBy(() -> world.operatorRollback(credentials.readToken(), Realm.LIVE, "C-311"))
                .isInstanceOf(CredentialRefusedException.class).hasMessageContaining("OPERATE");
        world.operatorRollback(credentials.operatorToken(), Realm.LIVE, "C-311");
        assertThat(jdbc.sql("select by_token from world.operator_actions where target = 'C-311' and at = :now")
                .param("now", java.sql.Timestamp.from(now())).query(String.class).single()).startsWith("operate_");
    }
}
