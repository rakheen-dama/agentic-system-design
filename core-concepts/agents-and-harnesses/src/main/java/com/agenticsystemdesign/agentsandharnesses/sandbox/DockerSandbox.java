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
 * docker create --label asd.sandbox.job=&lt;job&gt; --label asd.sandbox.attempt=&lt;n&gt;
 *     --network none --read-only --tmpfs /tmp --tmpfs /workspace:size=&lt;disk&gt; --cap-drop ALL
 *     --security-opt no-new-privileges --pids-limit --memory --memory-swap --cpus --user 65534 --runtime runc
 *     --mount type=bind,src=&lt;job dir&gt;,dst=/job,readonly
 *     eclipse-temurin:25-jdk-alpine sh -c 'cp -R /job/. /workspace/ &amp;&amp; exec "$@"' sh
 *     timeout -s KILL &lt;limit + 5s&gt; &lt;command&gt;
 * docker start --attach &lt;container&gt;
 * docker inspect &lt;container&gt;; docker rm --force &lt;container&gt;
 * </pre>
 * <ul>
 *   <li>Create, start, inspect: the exit code comes from the daemon, not the CLI, and counts only if the daemon
 *       says the container has {@code exited}. Any other state (created and never started, still running because
 *       the attach broke, removed) or a Docker failure is {@link SandboxUnavailableException}, never confused with
 *       code that exits 1 or 125.</li>
 *   <li>No host environment is passed in, so no credentials either.</li>
 *   <li>At the time limit the container is killed with {@code docker kill} before the CLI process is destroyed:
 *       destroying only the client leaves the container running (first build). {@code timeout -s KILL} inside is
 *       the backstop if this JVM dies first.</li>
 *   <li>Every job's container is removed when it ends, however it ends. Every container carries its job and the
 *       activity attempt running it ({@link JobLabel}); before a job starts, the containers of that job's earlier
 *       attempts are removed (a crashed or timed-out attempt's), never a later one's: a stale attempt still running
 *       can't kill the live attempt's container.</li>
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
    static final String ATTEMPT_LABEL = "asd.sandbox.attempt";

    /**
     * A {@link SandboxJob#label()} read as {@code <job>#<attempt>}: the job (one per activity, the same on every
     * attempt) and the activity attempt running it, 1 if the label has none. Callers that retry add their attempt.
     */
    record JobLabel(String job, int attempt) {

        static JobLabel of(String label) {
            int at = label.lastIndexOf('#');
            if (at > 0 && label.substring(at + 1).matches("[1-9]\\d{0,8}")) {
                return new JobLabel(labelValue(label.substring(0, at)), Integer.parseInt(label.substring(at + 1)));
            }
            return new JobLabel(labelValue(label), 1);
        }
    }

    /** A container of some job: its id and the attempt that made it (0 if it carries none). */
    record Container(String id, int attempt) { }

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
        JobLabel label = JobLabel.of(job.label());
        removeAttemptsBefore(label.job(), label.attempt());
        String container = "asd-sbx-" + UUID.randomUUID().toString().substring(0, 12);
        create(container, label, copy, job);
        return start(container, label.job(), job.timeoutMillis());
    }

    private void create(String container, JobLabel label, Path copy, SandboxJob job) {
        String memory = config.memory();
        List<String> args = new ArrayList<>(List.of("create", "--name", container,
                "--label", JOB_LABEL + "=" + label.job(), "--label", ATTEMPT_LABEL + "=" + label.attempt(),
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

    /** The container's own exit code, as the daemon recorded it, only once the daemon says it has exited. */
    private int exitCode(String container) {
        Call state = docker(DOCKER_CALL_LIMIT,
                List.of("inspect", "--format", "{{.State.Status}} {{.State.ExitCode}}", container));
        String[] fields = state.output().strip().split(" ");
        if (state.exitCode() != 0 || fields.length != 2 || !fields[1].matches("-?\\d+")) {
            throw new SandboxUnavailableException("docker lost the container: " + firstLine(state.output()), null);
        }
        if (!fields[0].equals("exited")) {
            throw new SandboxUnavailableException("the container has not exited (" + fields[0] + ")", null);
        }
        return Integer.parseInt(fields[1]);
    }

    /** Kills and removes the job's containers made by attempts before {@code attempt}; returns how many. */
    int removeAttemptsBefore(String job, int attempt) {
        List<String> stale = containers(job).stream().filter(c -> c.attempt() < attempt).map(Container::id).toList();
        if (!stale.isEmpty()) {
            List<String> args = new ArrayList<>(List.of("rm", "--force"));
            args.addAll(stale);
            docker(DOCKER_CALL_LIMIT, args);
            log.info("sandbox job={}: removed {} container(s) left by an earlier attempt", job, stale.size());
        }
        return stale.size();
    }

    /** The job's containers (running or not), with the attempt that made each. */
    List<Container> containers(String job) {
        Call listed = docker(DOCKER_CALL_LIMIT, List.of("ps", "--all", "--filter",
                "label=" + JOB_LABEL + "=" + labelValue(job),
                "--format", "{{.ID}} {{.Label \"" + ATTEMPT_LABEL + "\"}}"));
        if (listed.exitCode() != 0) {
            throw new SandboxUnavailableException("docker ps failed: " + firstLine(listed.output()), null);
        }
        return listed.output().lines().map(String::strip).filter(line -> !line.isEmpty()).map(line -> {
            String[] fields = line.split(" ", 2);
            boolean numbered = fields.length == 2 && fields[1].matches("\\d{1,9}");
            return new Container(fields[0], numbered ? Integer.parseInt(fields[1]) : 0);
        }).toList();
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
