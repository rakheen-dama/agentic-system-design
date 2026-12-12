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
