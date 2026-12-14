package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.conclude;
import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.lastEvidence;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ScriptedModel;
import com.agenticsystemdesign.incidentinvestigationagent.intake.AlertSignature;
import com.agenticsystemdesign.incidentinvestigationagent.intake.WebhookSecret;
import com.agenticsystemdesign.incidentinvestigationagent.support.DevServerTemporal;
import com.agenticsystemdesign.incidentinvestigationagent.support.PostgresContainer;
import com.agenticsystemdesign.incidentinvestigationagent.temporal.Workers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * H1: the worker dies in the middle of a model call, on a real Temporal server (the in-memory one never moves a dead
 * worker's tasks). A fresh worker carries the investigation on from its history: the finished step and its tool call
 * are not repeated, the interrupted step runs again under the same call key, and the investigation reports.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"agent.model.profile=scripted", "agent.world.today=2026-12-14T10:00:00Z",
                "agent.sandbox.worker-enabled=false"})
@Import({PostgresContainer.class, DevServerTemporal.class})
class WorkerRestartTest {

    @Autowired ScriptedModel model;
    @Autowired Workers workers;
    @Autowired JdbcClient jdbc;
    @Autowired WebhookSecret secret;
    @Autowired WebApplicationContext web;

    @Test
    void aWorkerRestartMidInvestigationRepeatsNoFinishedStep() throws Exception {
        AtomicReference<String> changes = new AtomicReference<>();
        model.on(Role.LEAD)
                .calls("get_recent_changes", "{\"service\":\"checkout-api\",\"from_min\":-60,\"to_min\":0}")
                .hangs() // step 2, first attempt: the worker dies under it
                .answers(r -> {
                    changes.set(lastEvidence(r));
                    return ScriptedModel.toolCalls(model.call("conclude", conclude("CONFIG_CHANGE", "checkout-api",
                            "C-311", "C-311 cut the payments client timeout.", changes.get())));
                });
        model.on(Role.VERIFIER).answers(r -> ScriptedModel.toolCalls(model.call("give_verdict", """
                {"verdict":"SUPPORTED","reason":"the timeouts began after C-311","evidence_ids":["%s"]}"""
                .formatted(changes.get()))));

        String inv = postAlert(startIncident("checkout-timeout"));
        await().atMost(Duration.ofSeconds(60)).until(() -> model.hanging() == 1);
        workers.kill();
        workers.start();
        await().atMost(Duration.ofSeconds(120)).until(() -> "REPORTED".equals(jdbc.sql(
                "select status from investigations where id = :i").param("i", inv).query(String.class).single()));

        assertThat(count("select count(*) from model_calls where investigation_id = :i and call_key = 'lead/step-1'",
                inv)).isEqualTo(1);
        assertThat(count("select count(*) from evidence where investigation_id = :i and author = 'lead'", inv))
                .isEqualTo(1);
        // The interrupted attempt was charged (FAILED or ABANDONED), the retry answered under the same key.
        assertThat(jdbc.sql("""
                        select outcome from model_calls where investigation_id = :i and call_key = 'lead/step-2'
                        order by id""").param("i", inv).query(String.class).list())
                .hasSize(2).last().isEqualTo("OK");
        assertThat(jdbc.sql("select label from reports where investigation_id = :i").param("i", inv)
                .query(String.class).single()).isEqualTo("LIKELY");
    }

    private int count(String sql, String inv) {
        return jdbc.sql(sql).param("i", inv).query(Integer.class).single();
    }

    private String startIncident(String scenario) throws Exception {
        return MockMvcBuilders.webAppContextSetup(web).build()
                .perform(MockMvcRequestBuilders.post("/demo/incidents/{s}/start", scenario)).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private String postAlert(String alert) throws Exception {
        String body = MockMvcBuilders.webAppContextSetup(web).build()
                .perform(MockMvcRequestBuilders.post("/webhooks/alerts").contentType(MediaType.APPLICATION_JSON)
                        .header(AlertSignature.HEADER, secret.sign(alert.getBytes(StandardCharsets.UTF_8)))
                        .content(alert))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return body.replaceAll(".*\"investigation_id\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    }
}
