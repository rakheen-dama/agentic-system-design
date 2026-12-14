package com.agenticsystemdesign.supportagent.support;

import com.agenticsystemdesign.supportagent.gateway.ScriptedModel;
import com.agenticsystemdesign.supportagent.temporal.Workers;
import com.agenticsystemdesign.supportagent.world.World;
import io.temporal.client.WorkflowClient;
import io.temporal.testing.TestWorkflowEnvironment;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

/**
 * Base class of the core tests: the whole app on the scripted model, Temporal's in-memory test server, and Postgres
 * with pgvector in a container. The Spring context is shared by every test class, so each test installs its own
 * customer ({@link #newCustomer()}): an untouched copy of Dana's world with suffixed ids. The server listens on a random
 * port ({@link #port}) so stream tests can read SSE with a real HTTP client; {@link #http()} is MockMvc for the rest.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"agent.model.provider=scripted", "agent.identity.dev-tokens=true"})
@Import({PostgresContainer.class, InMemoryTemporal.class})
public abstract class SupportTestSupport {

    @Autowired protected WorkflowClient client;
    @Autowired protected TestWorkflowEnvironment temporal;
    @Autowired protected Workers workers;
    @Autowired protected ScriptedModel model;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected World world;
    @Autowired protected WebApplicationContext web;
    @LocalServerPort protected int port;

    @BeforeEach
    void freshModel() {
        model.reset();
        if (!workers.isRunning()) {
            workers.start(); // a test that killed them must not leave the next one without workers
        }
    }

    /** The app's HTTP endpoints, in process, behind the real security filter chain. */
    protected MockMvc http() {
        return MockMvcBuilders.webAppContextSetup(web).apply(springSecurity()).build();
    }

    /** A customer with an untouched copy of the world: orders O-1001-x, O-1002-x... and the past case. */
    protected TestCustomer newCustomer() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String id = "cust-" + suffix;
        world.installCustomer(id, "Test " + suffix, "US", suffix, true);
        return new TestCustomer(id, suffix);
    }

    /** A test customer: {@link #order} and {@link #item} turn the world's ids into this customer's copies. */
    public record TestCustomer(String id, String suffix) {

        public String order(String base) {
            return World.id(base, suffix);
        }

        public String item(String base) {
            return World.id(base, suffix);
        }
    }
}
