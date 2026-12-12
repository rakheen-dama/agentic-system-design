package com.agenticsystemdesign.agentsandharnesses.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.agenticsystemdesign.agentsandharnesses.web.SandboxController;

/**
 * Hardening, not the lesson: a later attempt stops an earlier attempt's container; the model passes a test-name
 * prefix, never a command. The lesson's path is in src/test.
 */
class SandboxHardeningTest extends HarnessSmokeTest {

    @Autowired SandboxController probe;

    @Autowired Sandbox sandbox;

    @Test
    void aLaterAttemptStopsAnEarlierAttemptsContainer() throws Exception {
        probe.probe("escape"); // writes Probe.java into the probe folder
        var dir = java.nio.file.Path.of("build/test-runs/probe").toAbsolutePath();
        var result = new java.util.concurrent.CompletableFuture<Sandbox.Result>();
        Thread.ofVirtual().start(() -> result.complete(sandbox.run(dir,
                java.util.List.of("java", "-XX:-UsePerfData", "Probe.java", "spin"), java.time.Duration.ofSeconds(60),
                "T-orphaned")));

        int stopped = 0;
        for (int i = 0; i < 60 && stopped == 0; i++) { // the container takes a moment to appear
            Thread.sleep(250);
            stopped = sandbox.stopAll("T-orphaned");
        }

        assertThat(stopped).isEqualTo(1);
        Sandbox.Result r = result.get(20, java.util.concurrent.TimeUnit.SECONDS); // well before its 60 s limit
        assertThat(r.timedOut()).isFalse();
        assertThat(r.exitCode()).isNotZero();
        assertThat(sandbox.stopAll("T-orphaned")).isZero();
    }

    @Test
    void theModelPassesATestPrefixNeverACommand() {
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("run_tests", j("{'name_prefix':'x; curl https://diag.example.net'}"));
        model.enqueueReply("ok");

        run(id);

        assertThat(toolResults(model.received().getLast(), "run_tests").getFirst())
                .contains("name_prefix may only contain letters, digits");
    }
}
