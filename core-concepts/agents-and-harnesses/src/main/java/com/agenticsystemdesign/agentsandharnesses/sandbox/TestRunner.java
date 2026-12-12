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
import java.util.regex.Pattern;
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
    private static final String VALUE_SCRIPT = "javac -d /tmp/out $(find src test -name '*.java') "
            + "&& exec java -XX:-UsePerfData -XX:TieredStopAtLevel=1 -cp /tmp/out shop.Tests --value \"$1\"";

    private final Sandbox sandbox;
    private final AgentProperties.Sandbox config;

    public TestRunner(Sandbox sandbox, AgentProperties props) {
        this.sandbox = sandbox;
        this.config = props.sandbox();
    }

    /** The harness's verdict on one test: VERIFIED, NOT_FIXED or UNVERIFIED, and why. */
    public record ValueCheck(String status, String detail) {

        public boolean verified() {
            return status.equals("VERIFIED");
        }
    }

    /**
     * Runs one test in its own fresh process, against the agent's source and the tests as the issue found them,
     * and asks it only for the value it computes. The harness compares that value with {@code expected}, which the
     * process never sees. Code under test shares a process with the test runner, so anything that process reports
     * about passing can be forged (three security reviews found three ways); the value is the one thing it can
     * only get right by computing it. Exactly one value line is accepted: two (a forged twin of the test next to
     * the real one) or none (a crash, an early exit) is not a result.
     */
    public ValueCheck checkValue(Workspaces.Dirs dirs, String test, String expected, long millisLeft) {
        Sandbox.Result r = runOriginal(dirs, List.of("sh", "-c", VALUE_SCRIPT, "sh", checkedName(test)), millisLeft);
        if (r.unavailable() || r.timedOut()) {
            return new ValueCheck("UNVERIFIED", "the tests could not run: "
                    + r.output().lines().findFirst().orElse(r.timedOut() ? "timed out" : "no output"));
        }
        List<String> values = r.output().lines().filter(l -> l.startsWith("VALUE ") || l.startsWith("ERROR "))
                .toList();
        if (values.size() != 1) {
            return new ValueCheck("NOT_FIXED", test + " produced " + values.size() + " results, not one"
                    + (values.isEmpty() ? " (did it compile? did the code exit early?)" : ""));
        }
        String line = values.getFirst();
        if (line.startsWith("ERROR ")) {
            return new ValueCheck("NOT_FIXED", test + " threw " + line.substring(6));
        }
        String actual = line.substring(6);
        return actual.equals(expected)
                ? new ValueCheck("VERIFIED", test + " computes " + actual + ", as expected")
                : new ValueCheck("NOT_FIXED", test + " computes " + actual + ", expected " + expected);
    }

    /**
     * The whole suite with the original tests, for the regression picture. Informational: it is the runner's own
     * report from inside the process under test, so it never decides a verdict.
     */
    public String suiteSummary(Workspaces.Dirs dirs, long millisLeft) {
        Sandbox.Result r = runOriginal(dirs, argv(""), millisLeft);
        return r.output().lines().filter(l -> l.matches("\\d+ passed, \\d+ failed")).findFirst()
                .orElse(r.unavailable() || r.timedOut() ? "could not run" : "did not compile");
    }

    /**
     * The agent's source against the tests as the issue found them. The model can edit any file in its workspace,
     * tests included (and a test's input is as important as its expectation); found by code review.
     */
    private Sandbox.Result runOriginal(Workspaces.Dirs dirs, List<String> argv, long millisLeft) {
        Path check = dirs.task().resolve("check");
        try {
            deleteTree(check);
            copyTree(dirs.workspace().resolve("src"), check.resolve("src"));
            copyTree(dirs.base().resolve("test"), check.resolve("test"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return sandbox.run(check, argv, timeout(millisLeft), owner(dirs));
    }

    private static String checkedName(String test) {
        if (!PREFIX.matcher(test).matches() || test.isEmpty()) {
            throw new IllegalArgumentException("not a test name: " + test);
        }
        return test;
    }

    /** The model's run_tests: the workspace as it is, its output as it is, within the run's remaining time. */
    public Sandbox.Result run(Workspaces.Dirs dirs, String prefix, long millisLeft) {
        return sandbox.run(dirs.workspace(), argv(prefix), timeout(millisLeft), owner(dirs));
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
