package com.agenticsystemdesign.agentsandharnesses.support;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Base class of the tests that need a real Temporal server: the whole app on the scripted model, the dev server in a
 * container ({@link #devServer}), and a real Postgres. Real time: no time skipping here. Every run must end before
 * its test does, or it keeps holding its requester's admission slot for the next test.
 */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.demo-endpoints=true"})
@Import({HarnessTestConfiguration.class, DevServerTemporal.class})
public abstract class DevServerTestSupport extends HarnessTestBase {

    @Autowired protected TemporalDevServer devServer;
}
