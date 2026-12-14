package com.agenticsystemdesign.incidentinvestigationagent.support;

import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ScriptedModel;
import com.agenticsystemdesign.incidentinvestigationagent.intake.AlertSignature;
import com.agenticsystemdesign.incidentinvestigationagent.intake.WebhookSecret;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationStatus;
import com.agenticsystemdesign.incidentinvestigationagent.sources.SourcesFactory;
import com.agenticsystemdesign.incidentinvestigationagent.temporal.Workers;
import com.agenticsystemdesign.incidentinvestigationagent.world.World;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldClock;
import io.temporal.client.WorkflowClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Base class of the core tests: the whole app on the scripted model ({@link ScriptedModel}: every role answers from
 * a script), Temporal's in-memory test server, and Postgres in a container. The Spring context is shared by every
 * test class, so each test moves the world's clock 4 hours on ({@link #freshModelAndClock}): its incidents and alert
 * ids never meet another test's.
 *
 * <pre>{@code
 * model.on(Role.LEAD).calls("get_errors", "{\"service\":\"checkout-api\"}").says("...");
 * String alert = startIncident("checkout-timeout");          // materialised in the live realm at the clock's now
 * String inv = postAlert(alert);                             // signed, 202, the investigation id
 * awaitStatus(inv, InvestigationStatus.REPORTED);
 * }</pre>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"agent.model.profile=scripted", "agent.world.today=2026-12-14T10:00:00Z",
                "agent.sandbox.worker-enabled=false"})
@Import({PostgresContainer.class, InMemoryTemporal.class})
public abstract class IncidentTestSupport {

    @Autowired protected ScriptedModel model;
    @Autowired protected WorkflowClient client;
    @Autowired protected Workers workers;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected World world;
    @Autowired protected WorldClock clock;
    @Autowired protected SourcesFactory sources;
    @Autowired protected WebhookSecret secret;
    @Autowired protected WebApplicationContext web;

    @BeforeEach
    void freshModelAndClock() {
        model.reset();
        clock.advance(Duration.ofHours(4));
        if (!workers.isRunning()) {
            workers.start(); // a test that killed them must not leave the next one without workers
        }
    }

    /** The app's HTTP endpoints, in process. */
    protected MockMvc http() {
        return MockMvcBuilders.webAppContextSetup(web).build();
    }

    /** Starts a scenario in the live world at the clock's now; returns the alert JSON to post. */
    protected String startIncident(String scenario) throws Exception {
        MvcResult result = http().perform(MockMvcRequestBuilders.post("/demo/incidents/{s}/start", scenario))
                .andReturn();
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** Posts the alert signed; returns the investigation id from the 202. */
    protected String postAlert(String alertJson) throws Exception {
        MvcResult result = http().perform(MockMvcRequestBuilders.post("/webhooks/alerts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(AlertSignature.HEADER, secret.sign(alertJson.getBytes(StandardCharsets.UTF_8)))
                        .content(alertJson))
                .andReturn();
        if (result.getResponse().getStatus() != 202) {
            throw new AssertionError("expected 202, got " + result.getResponse().getStatus() + ": "
                    + result.getResponse().getContentAsString());
        }
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return body.replaceAll(".*\"investigation_id\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    }

    protected void awaitStatus(String investigationId, InvestigationStatus status) {
        await().atMost(Duration.ofSeconds(30)).until(() -> status.name().equals(statusOf(investigationId)));
    }

    protected String statusOf(String investigationId) {
        return jdbc.sql("select status from investigations where id = :i").param("i", investigationId)
                .query(String.class).optional().orElse(null);
    }

    protected Instant now() {
        return clock.now();
    }
}
