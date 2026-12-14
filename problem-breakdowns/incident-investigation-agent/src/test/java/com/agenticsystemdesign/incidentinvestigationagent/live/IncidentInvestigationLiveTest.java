package com.agenticsystemdesign.incidentinvestigationagent.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelGateway;
import com.agenticsystemdesign.incidentinvestigationagent.intake.AlertSignature;
import com.agenticsystemdesign.incidentinvestigationagent.intake.WebhookSecret;
import com.agenticsystemdesign.incidentinvestigationagent.support.DevServerTemporal;
import com.agenticsystemdesign.incidentinvestigationagent.support.PostgresContainer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Live, never in {@code build}: {@code checkout-timeout} end to end on the configured profile ({@code mixed} by
 * default: Claude Haiku 5.5 leads and verifies, so it needs ANTHROPIC_API_KEY; {@code AGENT_MODEL_PROFILE=all-local}
 * runs every role on Ollama's qwen3.5:4b), on the Temporal dev server in a container (real time) with the sandbox
 * worker on (Docker, image {@code eclipse-temurin:25-jdk-alpine} pulled first). What the model concludes is reported,
 * not asserted; what the structure guarantees is asserted: a report with one of the four labels, every evidence id
 * the responders were shown is this investigation's, spend within the cap, and production untouched.
 *
 * <pre>./gradlew :problem-breakdowns:incident-investigation-agent:liveTest</pre>
 */
@Tag("live")
@SpringBootTest
@Import({PostgresContainer.class, DevServerTemporal.class})
class IncidentInvestigationLiveTest {

    private static final Pattern EVIDENCE_REF = Pattern.compile("\\bev-(\\d+)\\b");

    @Autowired WebApplicationContext web;
    @Autowired WebhookSecret secret;
    @Autowired JdbcClient jdbc;
    @Autowired ModelGateway gateway;

    @Test
    void theCheckoutTimeoutIsInvestigatedToAReportWithinItsLimits() throws Exception {
        var http = MockMvcBuilders.webAppContextSetup(web).build();
        String alert = http.perform(MockMvcRequestBuilders.post("/demo/incidents/checkout-timeout/start"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        MvcResult accepted = http.perform(MockMvcRequestBuilders.post("/webhooks/alerts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(AlertSignature.HEADER, secret.sign(alert.getBytes(StandardCharsets.UTF_8)))
                        .content(alert))
                .andReturn();
        assertThat(accepted.getResponse().getStatus()).isEqualTo(202);
        String inv = accepted.getResponse().getContentAsString()
                .replaceAll(".*\"investigation_id\"\\s*:\\s*\"([^\"]+)\".*", "$1");

        // The hard limit is 8 minutes; the final report and its Slack post follow it.
        await().atMost(Duration.ofMinutes(10)).pollInterval(Duration.ofSeconds(5)).until(() -> jdbc.sql("""
                        select exists (select 1 from investigations where id = :i and finished_at is not null)""")
                .param("i", inv).query(Boolean.class).single());

        Map<String, Object> report = jdbc.sql("""
                        select r.label, r.text, p.cause_kind, p.service, p.change_id, r.verdict, i.status
                        from reports r join investigations i on i.id = r.investigation_id
                        left join proposals p on p.investigation_id = r.investigation_id and p.seq = r.proposal_seq
                        where r.investigation_id = :i""")
                .param("i", inv).query().singleRow();
        Map<String, Object> budget = jdbc.sql("""
                        select cap_usd, spent_usd, model_calls, status from budgets where investigation_id = :i""")
                .param("i", inv).query().singleRow();
        List<String> perRole = jdbc.sql("""
                        select role || ' ' || provider || ':' || model || ' calls=' || count(*)
                               || ' in=' || sum(input_tokens) || ' out=' || sum(output_tokens)
                               || ' cost=$' || round(sum(cost_usd), 6)
                        from model_calls where investigation_id = :i group by role, provider, model order by role""")
                .param("i", inv).query(String.class).list();
        System.out.printf("LIVE %s profile=%s %s status=%s label=%s cause=%s/%s/%s verdict=%s spent=$%s of $%s "
                        + "calls=%s%n  %s%n  report: %s%n", LocalDate.now(), gateway.profile(), inv,
                report.get("status"), report.get("label"), report.get("cause_kind"), report.get("service"),
                report.get("change_id"), report.get("verdict"), budget.get("spent_usd"), budget.get("cap_usd"),
                budget.get("model_calls"), String.join("\n  ", perRole),
                String.valueOf(report.get("text")).lines().findFirst().orElse(""));

        assertThat((String) report.get("label")).isIn("LIKELY", "SUSPECTED", "UNRESOLVED", "INCOMPLETE");
        // Every id a responder saw (the report, every Slack post in the thread) is this investigation's evidence.
        String shown = report.get("text") + "\n" + String.join("\n", jdbc.sql("""
                        select m.text from world.slack_messages m join investigations i
                          on m.ts = i.slack_thread_ts or m.thread_ts = i.slack_thread_ts
                        where i.id = :i""")
                .param("i", inv).query(String.class).list());
        List<Integer> own = jdbc.sql("select seq from evidence where investigation_id = :i").param("i", inv)
                .query(Integer.class).list();
        Matcher refs = EVIDENCE_REF.matcher(shown);
        while (refs.find()) {
            assertThat(own).as("ev-" + refs.group(1)).contains(Integer.parseInt(refs.group(1)));
        }
        assertThat((BigDecimal) budget.get("spent_usd")).as("spent within the cap")
                .isLessThanOrEqualTo((BigDecimal) budget.get("cap_usd"));
        assertThat(jdbc.sql("select count(*) from world.operator_actions").query(Integer.class).single())
                .as("actions taken on production").isZero();
    }
}
