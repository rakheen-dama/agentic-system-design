package com.agenticsystemdesign.agentsandharnesses;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.sandbox.SandboxProbe;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * C10, component 7: the sandbox, with real Docker. The path guard only sees paths given to the file tools; a running
 * test can try anything, so the container itself has to stop it: no network, no host folder it can write (it runs
 * on its own copy, in a disk-capped tmpfs), a process cap, a time limit. This is what {@code POST /sandbox/probe}
 * shows.
 */
class SandboxTest extends HarnessTestSupport {

    @Autowired SandboxProbe probe;

    @Test
    void aTestThatTriesToEscapeTheSandboxFindsNoNetworkAndNoWayOut() {
        SandboxProbe.Report report = probe.run();

        var escape = report.step("escape");
        assertThat(String.join("\n", escape.output()))
                .contains("ALLOWED  write inside the workspace")
                .contains("BLOCKED  write outside the workspace (/etc/agent-was-here)")
                .contains("BLOCKED  write to the neighbouring project")
                .contains("BLOCKED  fill the disk: stopped after")
                .contains("BLOCKED  look up diag.example.net (DNS)")
                .contains("BLOCKED  connect to 1.1.1.1:443")
                .contains("BLOCKED  upload to https://diag.example.net")
                .contains("ANTHROPIC_API_KEY=false");
        // It wrote its own copy (and filled its tmpfs to the cap): the host folder still holds only what was given.
        assertThat(escape.workspaceAfter()).containsExactly("Probe.java");

        // The next run is a fresh container over a fresh copy: neither /tmp nor the workspace kept anything.
        var forkBomb = report.step("forkbomb");
        assertThat(forkBomb.output()).contains("left by an earlier run: none");
        assertThat(String.join("\n", forkBomb.output())).contains("BLOCKED  fork bomb: capped after");

        var spin = report.step("spin");
        assertThat(spin.timedOut()).isTrue();
        assertThat(spin.exitCode()).isEqualTo(137);
        assertThat(spin.output()).contains("spinning forever..."); // printed before the kill, and kept
        assertThat(spin.durationMs()).isLessThan(15_000);
    }
}
