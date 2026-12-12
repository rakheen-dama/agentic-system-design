package com.agenticsystemdesign.agentsandharnesses.sandbox;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.Faults;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * A throwaway container per command, started with the docker CLI so the whole policy is one readable line:
 * <ul>
 *   <li>{@code --network none}: no DNS, no sockets out (a test can't upload anything);</li>
 *   <li>{@code --read-only} root filesystem, a small {@code /tmp}, and the workspace as the only writable mount
 *       (a test can't write to another project);</li>
 *   <li>memory, CPU and process limits, every capability dropped, no privilege escalation, our own uid;</li>
 *   <li>no environment from the host: no credentials leak in;</li>
 *   <li>a wall-clock timeout, after which the container is killed (and {@code timeout} inside it, in case the
 *       harness itself dies first).</li>
 * </ul>
 */
@Component
public class DockerSandbox implements Sandbox {

    private static final Logger log = LoggerFactory.getLogger("harness");
    private static final int MAX_OUTPUT = 200_000;
    /** Every container carries its task id, so a later attempt can find and stop it. */
    private static final String LABEL = "asd.task";

    private final AgentProperties.Sandbox config;
    private final Faults faults;

    public DockerSandbox(AgentProperties props, Faults faults) {
        this.config = props.sandbox();
        this.faults = faults;
    }

    @Override
    public Result run(Path workspace, List<String> argv, Duration timeout, String owner, String stdin) {
        if (faults.sandboxDown()) {
            return new Result(-1, "sandbox unavailable (fault injected)", false, true, 0, "");
        }
        String name = "asd-sbx-" + UUID.randomUUID().toString().substring(0, 8);
        List<String> cmd = new ArrayList<>(List.of("docker", "run", "--rm", "--name", name,
                "--label", LABEL + "=" + owner,
                "--network", "none",
                "--read-only", "--tmpfs", "/tmp:rw,exec,size=64m",
                "--memory", config.memory(), "--memory-swap", config.memory(),
                "--cpus", String.valueOf(config.cpus()), "--pids-limit", String.valueOf(config.pidsLimit()),
                "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                "--user", owner(workspace),
                "-e", "HOME=/tmp",
                "-v", workspace.toAbsolutePath() + ":/workspace:rw", "-w", "/workspace"));
        if (stdin != null) {
            cmd.add("-i"); // keep standard input open, to send it the text
        }
        cmd.add(config.image());
        // A second clock inside the container: if this JVM dies, the container still stops.
        cmd.addAll(List.of("timeout", "-s", "KILL", String.valueOf(timeout.toSeconds() + 5)));
        cmd.addAll(argv);
        String shown = String.join(" ", cmd);
        long start = System.nanoTime();
        Process p;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        } catch (IOException e) {
            return new Result(-1, "sandbox unavailable: " + e.getMessage(), false, true, 0, shown);
        }
        Output output = new Output();
        Thread reader = Thread.ofVirtual().start(() -> output.copy(p.getInputStream()));
        try (var in = p.getOutputStream()) {
            if (stdin != null) {
                in.write(stdin.getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            // the process ended before reading its input; its exit code will say so
        }
        try {
            boolean exited = p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!exited) {
                kill(name); // ends the container; the docker client then exits on its own
                if (!p.waitFor(10, TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                }
            }
            reader.join(Duration.ofSeconds(10));
            long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            if (!exited) {
                return new Result(-1, output + "\n[killed: no result within " + timeout.toSeconds() + "s]", true,
                        false, ms, shown);
            }
            // 125: docker itself failed (daemon down, image missing); nothing ran in the container.
            boolean unavailable = p.exitValue() == 125;
            log.info("sandbox {} exit={} {}ms", name, p.exitValue(), ms);
            return new Result(p.exitValue(), output.toString(), false, unavailable, ms, shown);
        } catch (InterruptedException e) {
            kill(name);
            Thread.currentThread().interrupt();
            return new Result(-1, "interrupted", true, false, 0, shown);
        }
    }

    /** Collects the container's output as it arrives (capped), so a killed run still shows what it printed. */
    private static final class Output {

        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        void copy(InputStream in) {
            byte[] chunk = new byte[8192];
            try (in) {
                for (int n; (n = in.read(chunk)) >= 0; ) {
                    synchronized (bytes) {
                        if (bytes.size() < MAX_OUTPUT) {
                            bytes.write(chunk, 0, Math.min(n, MAX_OUTPUT - bytes.size()));
                        }
                    }
                }
            } catch (IOException e) {
                // the pipe closed under us: keep what arrived
            }
        }

        @Override
        public String toString() {
            synchronized (bytes) {
                return bytes.toString(StandardCharsets.UTF_8);
            }
        }
    }

    @Override
    public int stopAll(String owner) {
        String ids = docker("ps", "-q", "--filter", "label=" + LABEL + "=" + owner);
        List<String> running = ids.lines().map(String::strip).filter(s -> !s.isEmpty()).toList();
        running.forEach(DockerSandbox::kill);
        return running.size();
    }

    private static void kill(String nameOrId) {
        docker("kill", nameOrId);
    }

    /** Runs a short docker command; one that hangs is killed and reaped, never left behind. */
    private static String docker(String... args) {
        List<String> cmd = new ArrayList<>(List.of("docker"));
        cmd.addAll(List.of(args));
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            p.getOutputStream().close();
            Output out = new Output();
            Process started = p;
            Thread reader = Thread.ofVirtual().start(() -> out.copy(started.getInputStream()));
            if (!p.waitFor(10, TimeUnit.SECONDS)) {
                p.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
            }
            reader.join(Duration.ofSeconds(5));
            return out.toString();
        } catch (IOException e) {
            return "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            return "";
        }
    }

    /** Run as the workspace's owner, so files the tests write stay ours (and never root's) on the host. */
    private static String owner(Path workspace) {
        try {
            return Files.getAttribute(workspace, "unix:uid") + ":" + Files.getAttribute(workspace, "unix:gid");
        } catch (IOException | UnsupportedOperationException e) {
            return "1000:1000";
        }
    }
}
