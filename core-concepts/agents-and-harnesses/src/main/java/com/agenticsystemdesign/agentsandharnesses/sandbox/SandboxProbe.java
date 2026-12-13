package com.agenticsystemdesign.agentsandharnesses.sandbox;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxJob;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxResult;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The demo of what the sandbox stops (POST /sandbox/probe). A probe program tries what a hostile or careless test
 * might: write outside its workspace, fill the disk, reach the network, fork without end, run forever. Each attempt
 * runs the way a test does: a fresh container over its own copy of the job's folder, so the report also shows that
 * nothing a run wrote reaches the host folder or the next run.
 */
@Component
public class SandboxProbe {

    /** How long the "spin" step may run before the sandbox kills it. */
    static final Duration SPIN_LIMIT = Duration.ofSeconds(5);

    /**
     * @param output         what the probe printed, line by line (kept even when it was killed)
     * @param workspaceAfter the files in this step's host folder after it ran: the probe wrote only its own copy
     */
    public record Step(String name, int exitCode, boolean timedOut, long durationMs, List<String> output,
                       List<String> workspaceAfter) { }

    public record Report(List<Step> steps) {

        public Step step(String name) {
            return steps.stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow();
        }
    }

    private final Sandbox sandbox;
    private final Path root;
    private final Duration limit;

    public SandboxProbe(Sandbox sandbox, AgentProperties properties) {
        this.sandbox = sandbox;
        this.root = properties.workspace().root().toAbsolutePath().normalize().resolve("probe");
        this.limit = properties.sandbox().timeout();
    }

    public Report run() {
        String label = "probe-" + UUID.randomUUID().toString().substring(0, 8);
        Path dir = root.resolve(label);
        try {
            List<Step> steps = new ArrayList<>();
            steps.add(step(dir, label, "escape", limit));
            steps.add(step(dir, label, "forkbomb", limit));
            steps.add(step(dir, label, "spin", SPIN_LIMIT));
            return new Report(steps);
        } finally {
            delete(dir);
        }
    }

    private Step step(Path dir, String label, String mode, Duration timeout) {
        Path copy = freshCopy(dir.resolve(mode));
        SandboxResult result = sandbox.run(new SandboxJob(label, copy.toString(),
                List.of("java", "-XX:-UsePerfData", "Probe.java", mode), timeout.toMillis()));
        return new Step(mode, result.exitCode(), result.timedOut(), result.durationMs(),
                result.output().lines().toList(), files(copy));
    }

    private static Path freshCopy(Path copy) {
        try (InputStream probe = new ClassPathResource("sandbox-probe/Probe.java").getInputStream()) {
            Files.createDirectories(copy);
            Files.write(copy.resolve("Probe.java"), probe.readAllBytes());
            return copy;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> files(Path copy) {
        try (Stream<Path> files = Files.list(copy)) {
            return files.map(f -> f.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Best effort: a leftover copy under build/ must not hide the report. */
    private static void delete(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path f : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(f);
            }
        } catch (IOException | UncheckedIOException e) {
            // left for the next clean of build/
        }
    }
}
