package com.agenticsystemdesign.personalassistant.support;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.cell.CellRegistry;
import com.agenticsystemdesign.personalassistant.gateway.ScriptedModel;
import com.agenticsystemdesign.personalassistant.temporal.Workers;
import com.agenticsystemdesign.personalassistant.world.Persona;
import com.agenticsystemdesign.personalassistant.world.World;
import com.agenticsystemdesign.personalassistant.world.WorldFaults;
import com.agenticsystemdesign.personalassistant.world.WorldSetup;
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

/**
 * Base class of the core tests: the whole app on the scripted model, Temporal's in-memory test server, and Postgres
 * with pgvector in a container. The Spring context is shared by every test class, so each test installs its own users
 * ({@link #newUser()}): a fresh cell (database + role) and a Maya-like world (her calendar, her partner Rui, her site
 * logins in the vault). The world's today is pinned to Monday 2026-12-14, so "Friday" is 2026-12-18.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"agent.model.provider=scripted", "agent.identity.dev-tokens=true", "agent.world.seed=false",
                "agent.world.today=2026-12-14"})
@Import({PostgresContainer.class, InMemoryTemporal.class})
public abstract class AssistantTestSupport {

    @Autowired protected WorkflowClient client;
    @Autowired protected TestWorkflowEnvironment temporal;
    @Autowired protected Workers workers;
    @Autowired protected ScriptedModel model;
    @Autowired protected JdbcClient control;
    @Autowired protected CellRegistry cells;
    @Autowired protected World world;
    @Autowired protected WorldSetup worldSetup;
    @Autowired protected WorldFaults faults;
    @Autowired protected WebApplicationContext web;
    @LocalServerPort protected int port;

    @BeforeEach
    void freshModelAndWorld() {
        model.reset();
        faults.reset();
        if (!workers.isRunning()) {
            workers.start(); // a test that killed them must not leave the next one without workers
        }
    }

    /** The app's HTTP endpoints, in process, behind the real security filter chain. */
    protected MockMvc http() {
        return MockMvcBuilders.webAppContextSetup(web).apply(springSecurity()).build();
    }

    /** A new Maya-like user with their own cell and accounts. */
    protected Persona newUser() {
        var persona = Persona.mayaLike("t_" + UUID.randomUUID().toString().substring(0, 8));
        worldSetup.install(persona);
        return persona;
    }

    protected Cell cellOf(Persona persona) {
        return cells.cell(persona.userId());
    }
}
