package com.agenticsystemdesign.incidentinvestigationagent.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationStatus;
import com.agenticsystemdesign.incidentinvestigationagent.sources.LogPage;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/**
 * WP0's smoke test: the module runs end to end on the placeholders. WP-C's C1 test
 * ({@code aRetriedAlertStartsOneInvestigationAndARelatedAlertJoinsIt}) takes its place.
 */
class AlertIntakeTest extends IncidentTestSupport {

    @Test
    void aSignedAlertStartsOneInvestigationAndAnUnsignedOneIsRefused() throws Exception {
        model.on(Role.LEAD).says("Checkout fails on payments timeouts.");
        String alert = startIncident("checkout-timeout");

        // The world holds the incident as of now: the errors began 6 minutes ago, the revert hasn't happened.
        LogPage errors = sources.forRealm(Realm.live()).logs("checkout", null, "ERROR",
                now().minus(Duration.ofHours(1)), now().plus(Duration.ofHours(1)), 5);
        assertThat(errors.total()).isBetween(1_000L, 2_500L);
        assertThat(errors.more()).isTrue();

        http().perform(post("/webhooks/alerts").contentType(MediaType.APPLICATION_JSON)
                        .header(AlertSignature.HEADER, "sha256=00").content(alert))
                .andExpect(status().isUnauthorized());

        String investigation = postAlert(alert);
        assertThat(postAlert(alert)).isEqualTo(investigation); // a retried webhook: the same investigation

        awaitStatus(investigation, InvestigationStatus.REPORTED);
        // A reply without tools gets one nudge; the second (the empty script's) ends it as UNRESOLVED.
        assertThat(jdbc.sql("select label from reports where investigation_id = :i")
                .param("i", investigation).query(String.class).single()).isEqualTo("UNRESOLVED");
        String alertId = alert.replaceAll(".*\"alert_id\"\\s*:\\s*\"([^\"]+)\".*", "$1");
        assertThat(jdbc.sql("select id from investigations where primary_alert_id = :a").param("a", alertId)
                .query(String.class).list()).containsExactly(investigation);
        // Two lead calls, each reserved before it was sent and settled after: nothing left reserved.
        assertThat(model.received(Role.LEAD)).hasSize(2);
        assertThat(jdbc.sql("""
                        select reserved_usd = 0 and spent_usd > 0 and model_calls = 2 from budgets
                        where investigation_id = :i""")
                .param("i", investigation).query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("select outcome from model_calls where investigation_id = :i").param("i", investigation)
                .query(String.class).list()).containsExactly("OK", "OK");
        assertThat(jdbc.sql("select spent_usd from budgets where investigation_id = :i").param("i", investigation)
                .query(BigDecimal.class).single()).isLessThan(new BigDecimal("0.001"));
    }
}
