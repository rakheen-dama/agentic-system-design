package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.conclude;
import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.lastEvidence;
import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.text;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelRequest;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelResponse;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ScriptedModel;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Delegation: independent leads as parallel child workflows, each in its own context, all under one budget. */
class SubagentsTest extends IncidentTestSupport {

    private static final Pattern SERVICE = Pattern.compile("Service: (\\S+)");

    @Test
    void independentLeadsRunInParallelUnderOneBudget() throws Exception {
        // Each subagent's first call waits for the other's: only leads that run at the same time get past the gate.
        CountDownLatch bothStarted = new CountDownLatch(2);
        AtomicBoolean concurrent = new AtomicBoolean(true);
        AtomicReference<String> leadSaw = new AtomicReference<>();
        model.on(Role.LEAD)
                .calls("delegate_leads", """
                        {"leads":[{"question":"Is payments failing on its own side?","service":"payments"},
                                  {"question":"Did a change on checkout-api start the errors?","service":"checkout-api"}]}""")
                .answers(r -> {
                    leadSaw.set(Scripts.lastToolResult(r));
                    return ScriptedModel.toolCalls(model.call("conclude", conclude("CONFIG_CHANGE", "checkout-api",
                            "C-311", "C-311 cut the payments client timeout.", lastEvidence(r))));
                });
        for (int k = 0; k < 2; k++) {
            model.on(Role.SUBAGENT).answers(r -> {
                bothStarted.countDown();
                try {
                    concurrent.compareAndSet(true, bothStarted.await(20, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return ScriptedModel.toolCalls(model.call("query_metrics",
                        "{\"service\":\"%s\",\"metric\":\"http_error_ratio\"}".formatted(service(r))));
            });
        }
        for (int k = 0; k < 2; k++) {
            model.on(Role.SUBAGENT).answers(this::report);
        }

        String inv = postAlert(startIncident("checkout-timeout"));
        awaitStatus(inv, InvestigationStatus.REPORTED);

        assertThat(concurrent).as("both leads were working at the same time").isTrue();
        // The lead got each lead's status, statement and evidence ids, and none of a subagent's own context.
        assertThat(leadSaw.get()).contains("Lead 1 (payments", "Lead 2 (checkout-api", "ESTABLISHED", "\"ev-");
        String leadContext = text(model.received(Role.LEAD).getLast().request());
        assertThat(leadContext).doesNotContain("Your lead:", "Evidence the lead investigator passed");
        assertThat(jdbc.sql("""
                        select count(*) from leads l join lead_evidence e
                          on e.investigation_id = l.investigation_id and e.lead_no = l.lead_no
                        where l.investigation_id = :i and l.status = 'ESTABLISHED'""")
                .param("i", inv).query(Integer.class).single()).isEqualTo(2);

        // Every call, the lead's, both subagents', the verifier's and the summarizer's (the report's prose), was
        // reserved on and charged to one budget row.
        assertThat(jdbc.sql("select distinct author from model_calls where investigation_id = :i order by author")
                .param("i", inv).query(String.class).list())
                .containsExactly(inv + "-r1-l1", inv + "-r1-l2", "lead", "summarizer", "verifier-p1");
        Map<String, Object> budget = jdbc.sql("""
                        select b.model_calls = (select count(*) from model_calls m where m.investigation_id = b.investigation_id)
                                   as counted,
                               b.spent_usd = (select sum(cost_usd) from model_calls m
                                              where m.investigation_id = b.investigation_id) as charged,
                               b.reserved_usd
                        from budgets b where b.investigation_id = :i""")
                .param("i", inv).query().singleRow();
        assertThat(budget).containsEntry("counted", true).containsEntry("charged", true);
        assertThat((BigDecimal) budget.get("reserved_usd")).isZero();
    }

    private ModelResponse report(ModelRequest r) {
        return ScriptedModel.toolCalls(model.call("report_lead", """
                {"status":"ESTABLISHED","statement":"%s error ratio checked over the window","evidence_ids":["%s"]}"""
                .formatted(service(r), lastEvidence(r))));
    }

    private static String service(ModelRequest r) {
        Matcher m = SERVICE.matcher(text(r));
        return m.find() ? m.group(1) : "unknown";
    }
}
