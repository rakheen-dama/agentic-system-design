package com.agenticsystemdesign.agentsandharnesses.support;

import io.temporal.testing.TestWorkflowEnvironment;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Base class of the core tests: the whole app on the scripted model, Temporal's in-memory test server (time
 * skipping: {@link #temporal}) and a real Postgres.
 */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.demo-endpoints=true"})
@Import({HarnessTestConfiguration.class, InMemoryTemporal.class})
public abstract class HarnessTestSupport extends HarnessTestBase {

    @Autowired protected TestWorkflowEnvironment temporal;
}
