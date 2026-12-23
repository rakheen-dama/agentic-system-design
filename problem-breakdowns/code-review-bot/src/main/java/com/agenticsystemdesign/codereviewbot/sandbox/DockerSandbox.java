package com.agenticsystemdesign.codereviewbot.sandbox;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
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
 * Runs repository code that nobody trusts. Guarantee: no network, a read-only root, no capabilities, an unprivileged
 * user, capped processes, memory, CPU and time, in a fresh container that is removed however the run ends. The docker
 * CLI, so the whole policy is on screen below.
 * <ul>
 *   <li>The files are mounted read-only and deleted after. Only {@code /tmp}, in memory, can be written. No host
 *       environment is passed in, so no credential either.</li>
 *   <li>Without Docker or the image the answer is {@link Run.Ended#NOT_RUN}, never that the code failed.</li>
 *   <li>At the limit the container is killed by name: ending only the CLI would leave it running. The {@code timeout}
 *       inside is the backstop if this process dies first.</li>
 * </ul>
 * Laptop gap: containers share the host's kernel. Production uses a microVM or gVisor, on hosts of its own (the workers
 * of the {@code sandbox} queue). (Adapted from incident-investigation-agent.)
 */
@Component
class DockerSandbox {

    static final String LABEL = "asd.review.experiment";
    private static final Logger log = LoggerFactory.getLogger("harness");
    private static final int OUTPUT_LIMIT_BYTES = 4 * 1024;

    private final String image;
    private final Duration limit;

    DockerSandbox(AgentProperties properties) {
        this.image = properties.sandbox().image();
        this.limit = properties.sandbox().timeLimit();
    }

    /** Compiles {@code files} and runs the class {@code Experiment} in them. */
    Run run(Map<String, String> files) {
        String unavailable = unavailable();
        if (unavailable != null) {
            return new Run(Run.Ended.NOT_RUN, unavailable);
        }
        String container = "asd-review-" + UUID.randomUUID().toString().substring(0, 12);
        Path dir = null;
        try {
            dir = writeFiles(files);
            return run(files, dir, container);
        } catch (IOException e) {
            return new Run(Run.Ended.NOT_RUN, String.valueOf(e.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("interrupted while " + container + " ran");
        } finally {
            docker(List.of("rm", "--force", container)); // --rm already did, unless the CLI died first
            delete(dir);
        }
    }

    private Run run(Map<String, String> files, Path dir, String container) throws IOException, InterruptedException {
        String script = "find . -name '*.java' > /tmp/sources && mkdir /tmp/out && "
                + "javac -proc:none -nowarn -d /tmp/out @/tmp/sources || exit " + Run.DID_NOT_COMPILE
                + "; exec java -cp /tmp/out Experiment";
        List<String> command = List.of("docker", "run", "--rm", "--name", container, "--label", LABEL,
                "--pull", "never",
                "--network", "none",                                       // no DNS, no sockets out
                "--read-only", "--tmpfs", "/tmp:rw,nosuid,nodev,size=64m", // only /tmp is writable, in memory
                "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                "--pids-limit", "128", "--memory", "512m", "--memory-swap", "512m", "--cpus", "1",
                "--user", "65534", "--env", "HOME=/tmp",
                "--mount", "type=bind,src=" + dir + ",dst=/job,readonly", "--workdir", "/job",
                image, "timeout", "-s", "KILL", String.valueOf(limit.toSeconds() + 5), "sh", "-c", script);
        long started = System.nanoTime();
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        try {
            Output output = new Output();
            Thread reader = Thread.ofVirtual().start(() -> output.drain(process.getInputStream()));
            boolean exited = process.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS);
            if (!exited) {
                docker(List.of("kill", container));
                process.waitFor(10, TimeUnit.SECONDS);
            }
            reader.join(Duration.ofSeconds(5));
            int exit = exited ? process.exitValue() : 137;
            log.info("experiment {} files={} exit={} timedOut={} {}ms", container, files.size(), exit, !exited,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            return new Run(exited ? Run.Ended.of(exit) : Run.Ended.TIMED_OUT, output.text().strip());
        } finally {
            process.destroyForcibly();
        }
    }

    /** Why no experiment can run here (no Docker, no image), or null. */
    String unavailable() {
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
        Path dir = Files.createTempDirectory("asd-review-").toRealPath();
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
