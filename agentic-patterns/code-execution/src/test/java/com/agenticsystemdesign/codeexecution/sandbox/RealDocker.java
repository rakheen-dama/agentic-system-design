package com.agenticsystemdesign.codeexecution.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.sandbox.Docker.DockerException;
import com.agenticsystemdesign.codeexecution.sandbox.Sandbox.Ended;
import com.agenticsystemdesign.codeexecution.tools.Door;
import com.agenticsystemdesign.codeexecution.tools.Functions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

/** For tests with a real Docker: each has a label of its own, and leaves nothing behind. */
abstract class RealDocker {

    static final Duration ORDER = Duration.ofSeconds(20);
    static final Duration TIME = Duration.ofSeconds(5);
    static final String TIMES_UP = "it ran longer than 5 seconds";

    final String owner = "test-" + UUID.randomUUID();
    final Docker docker = new Docker("docker", ORDER);

    @TempDir
    Path folder;

    /** A machine's first container can take many times as long as the next, and some tests give Docker three seconds. */
    @BeforeAll
    static void warmUp() throws Exception {
        Docker docker = new Docker("docker", Duration.ofMinutes(1));
        docker.open("test-" + UUID.randomUUID());
        assertThat(new DockerSandbox(docker, TIME).run("", "print('warm')", door()))
                .isEqualTo(Ended.finished("warm\n"));
    }

    @BeforeEach
    void open() throws Exception {
        docker.open(owner);
    }

    @AfterEach
    void nothingIsLeft() throws Exception {
        assertThat(containers() + docker.order("network", "ls", "--quiet", "--filter", "label=" + docker.label()))
                .as("of this test, in Docker").isEmpty();
    }

    String containers() throws DockerException {
        return docker.order("ps", "--all", "--quiet", "--filter", "label=" + docker.label());
    }

    Ended run(String program) {
        return new DockerSandbox(docker, TIME).run(Functions.python(Shop.TOOLS), program, door());
    }

    static Door door() {
        return new Door(Shop.TOOLS);
    }

    /** A sandbox with another command in place of Docker's, which gets three seconds for an order. */
    DockerSandbox with(String command) {
        return new DockerSandbox(opened(command, Duration.ofSeconds(3)), TIME);
    }

    Docker opened(String command, Duration limit) {
        Docker other = new Docker(command, limit);
        try {
            other.open(owner);
        } catch (DockerException e) { // programs may ask all the same
            assertThat(e).hasMessageStartingWith("there is no command");
        }
        return other;
    }

    /** @param lines what is done before the real Docker gets the order, which it then does */
    String script(String lines) throws Exception {
        Path script = Files.createTempDirectory(folder, "bin").resolve("docker"); // its name stands in messages
        Files.writeString(script, "#!/bin/bash\n" + lines + "\nexec docker \"$@\"\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        return script.toString();
    }
}
