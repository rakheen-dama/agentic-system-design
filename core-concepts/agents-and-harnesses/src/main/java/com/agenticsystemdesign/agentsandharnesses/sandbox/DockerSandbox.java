package com.agenticsystemdesign.agentsandharnesses.sandbox;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxJob;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxUnavailableException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Guarantee: code the agent wrote runs with no network, no host access, no persistence and a capped disk, and is
 * killed at its time limit. Each job is a fresh container, made with the docker CLI so the whole policy is on screen:
 * <pre>
 * docker create --label asd.sandbox.job=&lt;job&gt; --network none --read-only --tmpfs /tmp
 *     --tmpfs /workspace:size=&lt;disk&gt; --cap-drop ALL --security-opt no-new-privileges --pids-limit --memory
 *     --memory-swap --cpus --user 65534 --runtime runc --mount type=bind,src=&lt;job dir&gt;,dst=/job,readonly
 *     eclipse-temurin:25-jdk-alpine sh -c 'cp -R /job/. /workspace/ &amp;&amp; exec "$@"' sh
 *     timeout -s KILL &lt;limit + 5s&gt; &lt;command&gt;
 * docker start --attach &lt;container&gt;
 * docker inspect &lt;container&gt;; docker rm --force &lt;container&gt;
 * </pre>
 * <ul>
 *   <li>Create, start, inspect: the exit code comes from the daemon, not the CLI, so a Docker failure (create
 *       refused, daemon gone, container never started) is {@link SandboxUnavailableException}, and is never
 *       confused with code that exits 1 or 125.</li>
 *   <li>No host environment is passed in, so no credentials either.</li>
 *   <li>At the time limit the container is killed with {@code docker kill} before the CLI process is destroyed:
 *       destroying only the client leaves the container running (first build). {@code timeout -s KILL} inside is
 *       the backstop if this JVM dies first.</li>
 *   <li>Every job's container is removed when it ends, however it ends. Every container carries its job's label;
 *       before a job starts, any container with the same label is removed: a crashed or retried attempt's.</li>
 *   <li>The job's directory is mounted read-only; the command runs on a copy of it in a tmpfs capped at
 *       {@code agent.sandbox.disk} (which also counts against the container's memory). A job that writes past the
 *       cap gets "no space left on device", and nothing it writes reaches the host: its only output is what it
 *       prints.</li>
 * </ul>
 * Laptop gap: runc shares the host's kernel, so a kernel exploit escapes. Production runs each job in a microVM
 * (Firecracker) or gVisor ({@code agent.sandbox.runtime=runsc}) with egress denied.
 */
@Component
public class DockerSandbox implements Sandbox {

    static final String JOB_LABEL = "asd.sandbox.job";

    private static final Logger log = LoggerFactory.getLogger("harness");
    private static final int OUTPUT_LIMIT_BYTES = 256 * 1024;
    private static final Duration DOCKER_CALL_LIMIT = Duration.ofSeconds(30);
    private static final Duration CREATE_LIMIT = Duration.ofMinutes(5); // the first create may pull the image

    private final AgentProperties.Sandbox config;
    private final List<String> docker;

    @Autowired
    public DockerSandbox(AgentProperties properties) {
        this(properties.sandbox(), List.of("docker"));
    }

    /** @param docker the CLI and its global options, e.g. {@code docker --host ...} */
    DockerSandbox(AgentProperties.Sandbox config, List<String> docker) {
        this.config = config;
        this.docker = List.copyOf(docker);
    }

    @Override
    public SandboxResult run(SandboxJob job) {
        Path copy = mountable(job.hostDirectory());
        String label = labelValue(job.label());
        removeAll(label);
        String container = "asd-sbx-" + UUID.randomUUID().toString().substring(0, 12);
        create(container, label, copy, job);
        return start(container, label, job.timeoutMillis());
    }

    private void create(String container, String label, Path copy, SandboxJob job) {
        String memory = config.memory();
        List<String> args = new ArrayList<>(List.of("create", "--name", container,
                "--label", JOB_LABEL + "=" + label,
                "--network", "none",                                     // no DNS, no sockets out
                "--read-only", "--tmpfs", "/tmp:rw,noexec,nosuid,nodev,size=64m", // only /tmp and the copy are writable
                "--tmpfs", "/workspace:rw,noexec,nosuid,nodev,mode=1777,size=" + config.disk(), // the disk cap
                "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                "--pids-limit", String.valueOf(config.pidsLimit()),      // a fork bomb hits the cap
                "--memory", memory, "--memory-swap", memory, "--cpus", String.valueOf(config.cpus()),
                "--user", config.user(),
                "--runtime", config.runtime(),
                "--env", "HOME=/tmp",
                "--mount", "type=bind,src=" + copy + ",dst=/job,readonly", "--workdir", "/workspace",
                config.image(),
                "sh", "-c", "cp -R /job/. /workspace/ && exec \"$@\"", "sh", // run on a copy inside the cap
                "timeout", "-s", "KILL", String.valueOf(Math.ceilDiv(job.timeoutMillis(), 1000) + 5)));
        args.addAll(job.command());
        Call created;
        try {
            created = docker(CREATE_LIMIT, args);
        } catch (RuntimeException e) {
            cleanUp(container); // the daemon may have made it after the CLI gave up
            throw e;
        }
        if (created.exitCode() != 0) {
            throw new SandboxUnavailableException("docker create failed: " + firstLine(created.output()), null);
        }
    }

    private SandboxResult start(String container, String label, long timeoutMillis) {
        long started = System.nanoTime();
        Process process;
        try {
            process = new ProcessBuilder(command(List.of("start", "--attach", container)))
                    .redirectErrorStream(true).start();
        } catch (IOException e) {
            cleanUp(container);
            throw new SandboxUnavailableException("docker is not installed or not on the PATH", e);
        }
        BoundedOutput output = new BoundedOutput(OUTPUT_LIMIT_BYTES);
        Thread reader = Thread.ofVirtual().start(() -> output.drain(process.getInputStream()));
        try {
            boolean exited = process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS);
            if (!exited) {
                quietly(() -> docker(DOCKER_CALL_LIMIT, List.of("kill", container))); // the container, then the client
                process.waitFor(10, TimeUnit.SECONDS);
            }
            reader.join(Duration.ofSeconds(5));
            int exitCode = exited ? exitCode(container) : 137;
            long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            log.info("sandbox {} job={} exit={} timedOut={} {}ms", container, label, exitCode, !exited, millis);
            return new SandboxResult(exitCode, output.text(), !exited, millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("interrupted while sandbox container " + container + " ran");
        } finally {
            process.destroyForcibly(); // a no-op once the client has exited
            cleanUp(container);
        }
    }

    /** The container's own exit code, as the daemon recorded it. */
    private int exitCode(String container) {
        Call state = docker(DOCKER_CALL_LIMIT,
                List.of("inspect", "--format", "{{.State.ExitCode}} {{.State.StartedAt}}", container));
        String[] fields = state.output().strip().split(" ", 2);
        if (state.exitCode() != 0 || fields.length != 2 || !fields[0].matches("-?\\d+")) {
            throw new SandboxUnavailableException("docker lost the container: " + firstLine(state.output()), null);
        }
        if (fields[1].startsWith("0001-")) {
            throw new SandboxUnavailableException("the container never started", null);
        }
        return Integer.parseInt(fields[0]);
    }

    /** Kills and removes every container carrying this job label; returns how many there were. */
    int removeAll(String label) {
        List<String> found = containers(label);
        if (!found.isEmpty()) {
            List<String> args = new ArrayList<>(List.of("rm", "--force"));
            args.addAll(found);
            docker(DOCKER_CALL_LIMIT, args);
            log.info("sandbox job={}: removed {} container(s) left by an earlier attempt", label, found.size());
        }
        return found.size();
    }

    /** Ids of the containers (running or not) carrying this job label. */
    List<String> containers(String label) {
        Call listed = docker(DOCKER_CALL_LIMIT,
                List.of("ps", "--all", "--quiet", "--filter", "label=" + JOB_LABEL + "=" + labelValue(label)));
        if (listed.exitCode() != 0) {
            throw new SandboxUnavailableException("docker ps failed: " + firstLine(listed.output()), null);
        }
        return listed.output().lines().map(String::strip).filter(id -> !id.isEmpty()).toList();
    }

    /** Removes the container, even while this thread is being interrupted; failures are left to the next attempt. */
    private void cleanUp(String container) {
        boolean interrupted = Thread.interrupted();
        try {
            quietly(() -> docker(DOCKER_CALL_LIMIT, List.of("rm", "--force", container)));
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void quietly(Runnable dockerCall) {
        try {
            dockerCall.run();
        } catch (RuntimeException e) {
            log.warn("sandbox cleanup: {}", e.getMessage());
        }
    }

    private record Call(int exitCode, String output) { }

    /** A short docker command; one that hangs is destroyed, never left behind. */
    private Call docker(Duration limit, List<String> args) {
        Process process;
        try {
            process = new ProcessBuilder(command(args)).redirectErrorStream(true).start();
        } catch (IOException e) {
            throw new SandboxUnavailableException("docker is not installed or not on the PATH", e);
        }
        BoundedOutput output = new BoundedOutput(OUTPUT_LIMIT_BYTES);
        Thread reader = Thread.ofVirtual().start(() -> output.drain(process.getInputStream()));
        try {
            if (!process.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                throw new SandboxUnavailableException("docker " + args.getFirst() + " did not answer within "
                        + limit.toSeconds() + "s", null);
            }
            reader.join(Duration.ofSeconds(5));
            return new Call(process.exitValue(), output.text());
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new CancellationException("interrupted during docker " + args.getFirst());
        }
    }

    private List<String> command(List<String> args) {
        List<String> command = new ArrayList<>(docker);
        command.addAll(args);
        return command;
    }

    /** The job's directory must exist and be absolute; a comma would split the --mount option. */
    private static Path mountable(String hostDirectory) {
        Path path = Path.of(hostDirectory);
        if (!path.isAbsolute() || !Files.isDirectory(path) || hostDirectory.contains(",")) {
            throw new IllegalArgumentException("not a mountable directory: " + hostDirectory);
        }
        return path.normalize();
    }

    /**
     * Labels come from workflow and activity ids: kept to safe characters, the same way on every attempt. A label
     * that had to change gets a hash of the original, so two different ids never share one.
     */
    static String labelValue(String label) {
        String safe = label.replaceAll("[^A-Za-z0-9_.:-]", "_");
        if (safe.equals(label) && safe.length() <= 200) {
            return safe;
        }
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(label.getBytes(StandardCharsets.UTF_8)));
            return safe.substring(0, Math.min(safe.length(), 180)) + "-" + hash.substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every JDK has SHA-256
        }
    }

    private static String firstLine(String text) {
        return text.lines().findFirst().orElse("no output");
    }
}
