package com.agenticsystemdesign.agentsandharnesses.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxJob;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxUnavailableException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Hardening, not the lesson (C10 is): what happens to a container the harness stops, with real Docker. */
class DockerSandboxHardeningTest {

    private static final AgentProperties.Sandbox CONFIG = new AgentProperties.Sandbox(
            "eclipse-temurin:25-jdk-alpine", "runc", "65534", Duration.ofSeconds(60), "512m", 1.0, 128,
            "16m");

    private final DockerSandbox sandbox = new DockerSandbox(CONFIG, List.of("docker"));
    private final String label = "hardening-" + UUID.randomUUID().toString().substring(0, 8);
    private Path copy;

    @BeforeEach
    void freshCopy() throws Exception {
        copy = Files.createDirectories(Path.of("build/sandbox-hardening", label).toAbsolutePath());
    }

    @AfterEach
    void noContainerLeftBehind() {
        sandbox.removeAll(label);
    }

    private SandboxJob job(String script, Duration timeout) {
        return new SandboxJob(label, copy.toString(), List.of("sh", "-c", script), timeout.toMillis());
    }

    @Test
    void aKilledSandboxLeavesNoContainerAndKeepsItsOutput() {
        SandboxResult result = sandbox.run(job("echo started; sleep 60", Duration.ofSeconds(2)));

        assertThat(result.timedOut()).isTrue();
        assertThat(result.exitCode()).isEqualTo(137);
        assertThat(result.output()).contains("started");
        assertThat(result.durationMs()).isLessThan(15_000); // killed at 2 s, not at the in-container backstop
        // docker kill came first, so the container is gone, not just the CLI process that attached to it.
        await().atMost(Duration.ofSeconds(10)).until(() -> sandbox.containers(label).isEmpty());
    }

    @Test
    void aRetriedAttemptRemovesTheContainerItsEarlierAttemptLeftRunning() throws Exception {
        var earlier = CompletableFuture.supplyAsync(() -> sandbox.run(job("sleep 60", Duration.ofSeconds(60))));
        await().atMost(Duration.ofSeconds(30)).until(() -> !sandbox.containers(label).isEmpty());

        SandboxResult retry = sandbox.run(job("echo retried", Duration.ofSeconds(30)));

        assertThat(retry.output()).contains("retried");
        // Long before its 60 s, the stale attempt learns its container is gone: no result to trust, not a failed run.
        assertThatThrownBy(() -> earlier.get(20, TimeUnit.SECONDS))
                .hasCauseInstanceOf(SandboxUnavailableException.class);
        await().atMost(Duration.ofSeconds(10)).until(() -> sandbox.containers(label).isEmpty());
    }

    @Test
    void aJobThatWritesPastItsDiskCapFailsInsideItsCopyAndTheHostFolderIsUntouched() throws Exception {
        Files.writeString(copy.resolve("input.txt"), "from the host");

        SandboxResult result = sandbox.run(job("cat input.txt; echo changed > input.txt; "
                + "dd if=/dev/zero of=fill.bin bs=1M count=64 2>&1; echo dd-exit=$?", Duration.ofSeconds(30)));

        assertThat(result.output()).contains("from the host").contains("No space left on device")
                .contains("dd-exit=1");
        // The job ran on its own capped copy: the host folder has the input, unchanged, and nothing else.
        assertThat(Files.readString(copy.resolve("input.txt"))).isEqualTo("from the host");
        try (var files = Files.list(copy)) {
            assertThat(files.map(f -> f.getFileName().toString())).containsExactly("input.txt");
        }
    }

    @Test
    void aDockerThatCannotBeReachedIsUnavailableNotAFailedRun() {
        var down = new DockerSandbox(CONFIG, List.of("docker", "--host", "unix:///nonexistent/docker.sock"));

        assertThatThrownBy(() -> down.run(job("echo hi", Duration.ofSeconds(10))))
                .isInstanceOf(SandboxUnavailableException.class);
    }
}
