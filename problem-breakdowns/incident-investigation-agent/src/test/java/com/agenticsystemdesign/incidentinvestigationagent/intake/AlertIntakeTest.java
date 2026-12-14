package com.agenticsystemdesign.incidentinvestigationagent.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ScriptedModel;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationStatus;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationWorkflow;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** Intake: one investigation per alert id, and a related alert joins the investigation that is already open. */
class AlertIntakeTest extends IncidentTestSupport {

    @Test
    void aRetriedAlertStartsOneInvestigationAndARelatedAlertJoinsIt() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        model.on(Role.LEAD).answers(r -> { // the checkout investigation stays open until the test lets it go
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return ScriptedModel.text("Checkout fails on payments timeouts.");
        });
        String checkout = startIncident("checkout-timeout");

        // Signed over the raw bytes: a wrong signature is refused before anything is read.
        http().perform(post("/webhooks/alerts").contentType(MediaType.APPLICATION_JSON)
                        .header(AlertSignature.HEADER, "sha256=00").content(checkout))
                .andExpect(status().isUnauthorized());

        // A retried webhook (the sender never saw the 202) gets the same investigation, 202 both times.
        String inv = postAlert(checkout);
        assertThat(postAlert(checkout)).isEqualTo(inv);
        await().atMost(Duration.ofSeconds(20)).until(() -> model.received(Role.LEAD).size() == 1);

        // payments is one edge from checkout-api (checkout calls it): its alert during the investigation joins it.
        String payments = alert("payments-latency", "payments", "Payments p99 latency above 2 s");
        assertThat(postAlert(payments)).isEqualTo(inv);
        assertThat(postAlert(payments)).as("a retried related alert").isEqualTo(inv);
        assertThat(jdbc.sql("select count(*) from alerts where investigation_id = :i").param("i", inv)
                .query(Integer.class).single()).isEqualTo(2);
        InvestigationWorkflow workflow = client.newWorkflowStub(InvestigationWorkflow.class, inv);
        await().atMost(Duration.ofSeconds(10)).until(() -> workflow.status().alerts() == 2);

        // notifications has no edge to checkout-api: its alert opens its own investigation.
        String other = postAlert(alert("notifications-bounces", "notifications", "Email bounce rate above 5 %"));
        assertThat(other).isNotEqualTo(inv);

        release.countDown();
        awaitStatus(inv, InvestigationStatus.REPORTED);
        awaitStatus(other, InvestigationStatus.REPORTED);
        assertThat(workflow.status().alerts()).as("the retried signal counted once").isEqualTo(2);
        assertThat(jdbc.sql("select primary_alert_id from investigations where id in (:a, :b) order by id")
                .param("a", inv).param("b", other).query(String.class).list())
                .hasSize(2).doesNotContain(alertId(payments));
    }

    /** An alert from the monitoring system, fired at the world's now (postAlert signs it). */
    private String alert(String name, String service, String summary) {
        return """
                {"alert_id":"%s-%d","service":"%s","triggered_at":"%s","summary":"%s",\
                "source_url":"https://alerts.marlow.example/%s","slack_channel":"#incidents"}"""
                .formatted(name, now().getEpochSecond(), service, now(), summary, name);
    }

    private static String alertId(String alertJson) {
        return alertJson.replaceAll(".*\"alert_id\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    }
}
