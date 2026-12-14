package com.agenticsystemdesign.incidentinvestigationagent.sandbox;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Guarantee: an experiment runs a repository's code with no network, a read-only root, no capabilities, an
 * unprivileged user, capped processes, memory and CPU, and a time limit, in a fresh container that is removed however
 * the run ends. The docker CLI, so the whole policy is on screen:
 * <pre>
 * docker run --rm --name asd-exp-&lt;id&gt; --label asd.incident.experiment=&lt;investigation&gt; --pull never
 *     --network none --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges
 *     --pids-limit 128 --memory 512m --memory-swap 512m --cpus 1 --user 65534
 *     --mount type=bind,src=&lt;job dir&gt;,dst=/job,readonly --workdir /job
 *     eclipse-temurin:25-jdk-alpine timeout -s KILL &lt;limit + 5&gt; sh experiments/&lt;scenario&gt;/run.sh
 * </pre>
 * <ul>
 *   <li>The job directory holds the revision's files, written here and deleted after; the container can't change
 *       them, and nothing it writes (only {@code /tmp}, in memory) outlives it. No host environment is passed in.</li>
 *   <li>{@code --pull never}: nothing is downloaded at run time. Without Docker or the image the result says the
 *       experiment couldn't run ({@link ExperimentResult#ran()} false), never that the code failed.</li>
 *   <li>At the limit the container is killed with {@code docker kill}: destroying only the CLI leaves it running.
 *       {@code timeout -s KILL} inside is the backstop if this JVM dies first. Output is capped.</li>
 * </ul>
 * Laptop gap: runc shares the host's kernel. Production runs experiments in a microVM (Firecracker) or gVisor, on
 * hosts of their own (the {@code sandbox} task queue's workers).
 */
@Component
public class DockerSandbox implements Sandbox {

    static final String LABEL = "asd.incident.experiment";
    private static final Logger log = LoggerFactory.getLogger("harness");
    private static final int OUTPUT_LIMIT_BYTES = 16 * 1024;

    private final String image;
    private final Duration limit;

    DockerSandbox(AgentProperties properties) {
        this.image = properties.sandbox().image();
        this.limit = properties.sandbox().timeLimit();
    }

    @Override
    public ExperimentResult run(ExperimentJob job) {
        String unavailable = unavailable();
        if (unavailable != null) {
            return ExperimentResult.notRun(job.revision(), "the experiment couldn't run: " + unavailable);
        }
        String container = "asd-exp-" + UUID.randomUUID().toString().substring(0, 12);
        Path dir = null;
        try {
            dir = writeFiles(job.files());
            return run(job, container, dir);
        } catch (IOException e) {
            return ExperimentResult.notRun(job.revision(), "the experiment couldn't run: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("interrupted while experiment " + container + " ran");
        } finally {
            docker(List.of("rm", "--force", container)); // --rm already did, unless the CLI died first
            delete(dir);
        }
    }

    private ExperimentResult run(ExperimentJob job, String container, Path dir)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("docker", "run", "--rm", "--name", container,
                "--label", LABEL + "=" + job.investigationId(), "--pull", "never",
                "--network", "none",                                       // no DNS, no sockets out
                "--read-only", "--tmpfs", "/tmp:rw,nosuid,nodev,size=64m", // only /tmp is writable, in memory
                "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                "--pids-limit", "128", "--memory", "512m", "--memory-swap", "512m", "--cpus", "1",
                "--user", "65534", "--env", "HOME=/tmp",
                "--mount", "type=bind,src=" + dir + ",dst=/job,readonly", "--workdir", "/job",
                image, "timeout", "-s", "KILL", String.valueOf(limit.toSeconds() + 5), "sh", job.script()));
        long started = System.nanoTime();
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        Output output = new Output();
        Thread reader = Thread.ofVirtual().start(() -> output.drain(process.getInputStream()));
        boolean exited = process.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS);
        if (!exited) {
            docker(List.of("kill", container));
            process.waitFor(10, TimeUnit.SECONDS);
        }
        process.destroyForcibly();
        reader.join(Duration.ofSeconds(5));
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        int exitCode = exited ? process.exitValue() : 137;
        log.info("experiment {} {}@{} {} exit={} timedOut={} {}ms", container, job.repo(), job.revision(),
                job.scenario(), exitCode, !exited, millis);
        if (exitCode == 125) { // docker itself failed, before the code ran
            return ExperimentResult.notRun(job.revision(), "the experiment couldn't run: " + output.text().strip());
        }
        return new ExperimentResult(job.revision(), exitCode, !exited, millis, output.text());
    }

    /** Why no experiment can run here (no Docker, no image), or null. */
    private String unavailable() {
        Call check = docker(List.of("image", "inspect", "--format", "{{.Id}}", image));
        if (check.exitCode() == 0) {
            return null;
        }
        return check.output().contains("No such image")
                ? "image " + image + " is not present (docker pull " + image + ")"
                : "Docker is not available (" + check.output().lines().findFirst().orElse("no answer") + ")";
    }

    /** The revision's files in a fresh directory the container's user can read; no path may leave it. */
    private static Path writeFiles(Map<String, String> files) throws IOException {
        Path dir = Files.createTempDirectory("asd-exp-").toRealPath();
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
        for (var file : files.entrySet()) {
            Path target = dir.resolve(file.getKey()).normalize();
            if (!target.startsWith(dir) || target.equals(dir)) {
                throw new IOException("a repository path leaves the checkout: " + file.getKey());
            }
            Files.createDirectories(target.getParent());
            Files.writeString(target, file.getValue());
        }
        try (Stream<Path> all = Files.walk(dir)) {
            for (Path p : all.toList()) {
                Files.setPosixFilePermissions(p, PosixFilePermissions.fromString(
                        Files.isDirectory(p) ? "rwxr-xr-x" : "rw-r--r--"));
            }
        }
        return dir;
    }

    private static void delete(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> all = Files.walk(dir)) {
            for (Path p : all.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            log.warn("experiment: could not delete {}: {}", dir, e.getMessage());
        }
    }

    private record Call(int exitCode, String output) { }

    /** A short docker command (exit -1 if the CLI isn't there or hangs). */
    private static Call docker(List<String> args) {
        List<String> command = new ArrayList<>(List.of("docker"));
        command.addAll(args);
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            Output output = new Output();
            Thread reader = Thread.ofVirtual().start(() -> output.drain(process.getInputStream()));
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new Call(-1, "docker " + args.getFirst() + " did not answer within 30 s");
            }
            reader.join(Duration.ofSeconds(5));
            return new Call(process.exitValue(), output.text());
        } catch (IOException e) {
            return new Call(-1, "docker is not installed or not on the PATH");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Call(-1, "interrupted");
        }
    }

    /** Output collected as it arrives, up to a cap; past it the stream is drained and dropped. */
    private static final class Output {

        private final ByteArrayOutputStream kept = new ByteArrayOutputStream();
        private long dropped;

        void drain(InputStream in) {
            byte[] chunk = new byte[8192];
            try (in) {
                for (int n; (n = in.read(chunk)) >= 0; ) {
                    synchronized (this) {
                        int room = Math.max(0, OUTPUT_LIMIT_BYTES - kept.size());
                        kept.write(chunk, 0, Math.min(n, room));
                        dropped += Math.max(0, n - room);
                    }
                }
            } catch (IOException e) {
                // the pipe closed under us: keep what arrived
            }
        }

        synchronized String text() {
            String text = kept.toString(StandardCharsets.UTF_8);
            return dropped == 0 ? text : text + "\n[output truncated: " + dropped + " more bytes]";
        }
    }
}
