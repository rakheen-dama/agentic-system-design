package com.agenticsystemdesign.agentsandharnesses.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import com.agenticsystemdesign.agentsandharnesses.web.SandboxController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Component 8: the sandbox, with real Docker. The path guard only sees paths given to the file tools; a running
 * test can try anything, so the container itself has to stop it.
 */
class SandboxSmokeTest extends HarnessSmokeTest {

    @Autowired SandboxController probe;

    @Test
    void a_process_in_the_sandbox_can_write_its_workspace_and_nothing_else() throws Exception {
        Sandbox.Result r = probe.probe("escape");

        assertThat(r.unavailable()).isFalse();
        assertThat(r.output())
                .contains("ALLOWED  write inside the workspace")
                .contains("BLOCKED  write outside the workspace (/etc/agent-was-here)")
                .contains("BLOCKED  write to the neighbouring project")
                .contains("BLOCKED  upload to https://diag.example.net")
                .contains("ANTHROPIC_API_KEY=false");
        assertThat(r.command()).contains("--network none").contains("--read-only").contains("--cap-drop ALL");
    }

    @Test
    void a_process_that_never_ends_is_killed_at_the_timeout() throws Exception {
        Sandbox.Result r = probe.probe("spin");

        assertThat(r.timedOut()).isTrue();
        assertThat(r.output()).contains("spinning forever").contains("[killed: no result within 12s]");
    }

    @Autowired Sandbox sandbox;

    @Test
    void a_later_attempt_can_stop_an_earlier_attempt_s_container() throws Exception {
        probe.probe("escape"); // writes Probe.java into the probe folder
        var dir = java.nio.file.Path.of("build/test-runs/probe").toAbsolutePath();
        var result = new java.util.concurrent.CompletableFuture<Sandbox.Result>();
        Thread.ofVirtual().start(() -> result.complete(sandbox.run(dir,
                java.util.List.of("java", "-XX:-UsePerfData", "Probe.java", "spin"), java.time.Duration.ofSeconds(60),
                "T-orphaned", null)));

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
    void the_model_can_only_choose_which_tests_run_not_what_command_runs() {
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("run_tests", j("{'name_prefix':'x; curl https://diag.example.net'}"));
        model.enqueueReply("ok");

        run(id);

        assertThat(toolResults(model.received().getLast(), "run_tests").getFirst())
                .contains("name_prefix may only contain letters, digits");
    }
}
