package com.agenticsystemdesign.agentsandharnesses.sandbox;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.task.Workspaces;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * Compiles the workspace and runs its tests in the sandbox. The command is the harness's, not the model's: the
 * model may only pass a test-name prefix, which is checked and handed over as an argument, never spliced into the
 * shell string.
 */
@Component
public class TestRunner {

    private static final Pattern PREFIX = Pattern.compile("[A-Za-z0-9_.]{0,80}");
    private static final String SCRIPT = "javac -d /tmp/out $(find src test -name '*.java') "
            + "&& exec java -XX:-UsePerfData -XX:TieredStopAtLevel=1 -cp /tmp/out shop.Tests \"$1\"";

    private final Sandbox sandbox;
    private final AgentProperties.Sandbox config;

    public TestRunner(Sandbox sandbox, AgentProperties props) {
        this.sandbox = sandbox;
        this.config = props.sandbox();
    }

    /**
     * The harness's own verdict on a test run. Results count only from lines carrying the one-time token the harness
     * sent the runner on standard input: code under test shares the runner's process and can print "PASS x" or exit
     * early, but it never sees the token (the runner reads it before any shop class loads). Found by review.
     */
    public record Verdict(Sandbox.Result run, Set<String> passed, String summary) {

        public boolean ran() {
            return !run.unavailable() && !run.timedOut();
        }

        public boolean passed(String test) {
            return ran() && passed.contains(test);
        }
    }

    /**
     * The agent's source against the tests as the issue found them. The model can edit any file in its workspace,
     * tests included; a check that ran the workspace's own tests would accept a weakened test as a fix (found by
     * code review). The verifier and the approval request both use this.
     */
    public Verdict runOriginalTests(Workspaces.Dirs dirs, String prefix, long millisLeft) {
        Path check = dirs.task().resolve("check");
        try {
            deleteTree(check);
            copyTree(dirs.workspace().resolve("src"), check.resolve("src"));
            copyTree(dirs.base().resolve("test"), check.resolve("test"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String token = UUID.randomUUID().toString();
        Sandbox.Result r = sandbox.run(check, argv(prefix), timeout(millisLeft), owner(dirs), token + "\n");
        List<String> trusted = r.output().lines().filter(l -> l.startsWith(token + " "))
                .map(l -> l.substring(token.length() + 1)).toList();
        Set<String> passed = trusted.stream().filter(l -> l.startsWith("PASS ")).map(l -> l.substring(5))
                .collect(Collectors.toSet());
        String summary = trusted.stream().filter(l -> l.matches("\\d+ passed, \\d+ failed")).findFirst()
                .orElse("no result from the test runner (did it compile?)");
        return new Verdict(r, passed, summary);
    }

    /** The model's run_tests: the workspace as it is, its output as it is, within the run's remaining time. */
    public Sandbox.Result run(Workspaces.Dirs dirs, String prefix, long millisLeft) {
        return sandbox.run(dirs.workspace(), argv(prefix), timeout(millisLeft), owner(dirs), null);
    }

    private List<String> argv(String prefix) {
        String p = prefix == null ? "" : prefix.strip();
        if (!PREFIX.matcher(p).matches()) {
            throw new ToolException("name_prefix may only contain letters, digits, '_' and '.', e.g. checkout.");
        }
        return List.of("sh", "-c", SCRIPT, "sh", p);
    }

    /** The sandbox's own limit, or less if the run's hard deadline comes first (found by review). */
    private Duration timeout(long millisLeft) {
        if (millisLeft <= 0) {
            throw new ToolException("The run's deadline has passed; the tests were not started.");
        }
        return millisLeft < config.timeout().toMillis() ? Duration.ofMillis(millisLeft) : config.timeout();
    }

    private static String owner(Workspaces.Dirs dirs) {
        return dirs.task().getFileName().toString();
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path f : files.toList()) {
                Path target = to.resolve(from.relativize(f).toString());
                if (Files.isDirectory(f, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(target);
                } else if (Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)) { // links are not copied
                    Files.copy(f, target);
                }
            }
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path f : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(f);
            }
        }
    }
}
