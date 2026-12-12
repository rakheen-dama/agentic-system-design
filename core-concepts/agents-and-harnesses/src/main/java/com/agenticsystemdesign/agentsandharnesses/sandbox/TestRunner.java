package com.agenticsystemdesign.agentsandharnesses.sandbox;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.agent.VerificationCases;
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
    private static final String PROBE_SCRIPT = "javac -proc:none -d /tmp/out $(find src harness -name '*.java') "
            + "&& exec java -XX:-UsePerfData -XX:TieredStopAtLevel=1 -cp /tmp/out harness.Probe";

    private final Sandbox sandbox;
    private final AgentProperties.Sandbox config;

    public TestRunner(Sandbox sandbox, AgentProperties props) {
        this.sandbox = sandbox;
        this.config = props.sandbox();
    }

    /** The harness's verdict on an issue's cases: VERIFIED, NOT_FIXED or UNVERIFIED, and why. */
    public record ValueCheck(String status, String detail) {

        public boolean verified() {
            return status.equals("VERIFIED");
        }
    }

    /**
     * Evaluates each case's expression against the agent's source in a fresh process: a probe the harness writes,
     * compiled with the agent's src/ and no test code, prints one line per case, and the harness compares each value
     * with the expected one. Code under test shares the probe's process, so it can print whatever it likes (four
     * reviews found four ways to fake a report): but it can only print the right value for a hidden case by
     * computing it. Each case must give exactly one value. Hidden cases are reported by number, never by input, so
     * nothing that reaches the model gives them away.
     */
    public ValueCheck checkCases(Workspaces.Dirs dirs, List<VerificationCases.Case> cases, long millisLeft) {
        Sandbox.Result r;
        try {
            Path probeDir = dirs.task().resolve("verify");
            deleteTree(probeDir);
            // Only the shop package: a class the agent's code adds elsewhere (harness.Checkout, say) could otherwise
            // stand in for the real one in the probe (found by a security review).
            copyTree(dirs.workspace().resolve("src/shop"), probeDir.resolve("src/shop"));
            Files.createDirectories(probeDir.resolve("harness"));
            Files.writeString(probeDir.resolve("harness/Probe.java"), probe(cases));
            r = sandbox.run(probeDir, List.of("sh", "-c", PROBE_SCRIPT), timeout(millisLeft), owner(dirs));
        } catch (IOException | UncheckedIOException e) {
            return new ValueCheck("UNVERIFIED", "could not prepare the check: " + e.getMessage());
        } catch (ToolException e) {
            return new ValueCheck("UNVERIFIED", "no time left to verify");
        }
        if (r.unavailable() || r.timedOut()) {
            return new ValueCheck("UNVERIFIED", "the check could not run: "
                    + r.output().lines().findFirst().orElse(r.timedOut() ? "timed out" : "no output"));
        }
        int hiddenCount = (int) cases.stream().filter(VerificationCases.Case::hidden).count();
        for (int i = 0, hidden = 0; i < cases.size(); i++) {
            var c = cases.get(i);
            String label = c.hidden() ? "hidden case " + (++hidden) + " of " + hiddenCount : c.name();
            String prefixValue = "VALUE " + i + " ";
            String prefixError = "ERROR " + i + " ";
            List<String> lines = r.output().lines().filter(l -> l.startsWith(prefixValue) || l.startsWith(prefixError))
                    .toList();
            if (lines.size() != 1) {
                return new ValueCheck("NOT_FIXED", label + " produced " + lines.size() + " results, not one"
                        + (lines.isEmpty() ? " (did it compile? did the code exit early?)" : ""));
            }
            String line = lines.getFirst();
            if (line.startsWith(prefixError)) {
                // The exception's class only: its message is text the agent's code wrote.
                return new ValueCheck("NOT_FIXED", label + " threw"
                        + (c.hidden() ? "" : " " + shown(line.substring(prefixError.length()).split(":")[0])));
            }
            String actual = line.substring(prefixValue.length());
            if (!actual.equals(c.expected())) {
                return new ValueCheck("NOT_FIXED", c.hidden() ? label + " does not compute what it should"
                        : label + " computes " + shown(actual) + ", expected " + c.expected());
            }
        }
        var visible = cases.getFirst();
        return new ValueCheck("VERIFIED", visible.name() + " computes " + visible.expected() + ", as expected"
                + (hiddenCount == 0 ? "" : ", and so " + (hiddenCount == 1 ? "does 1 hidden case" : "do " + hiddenCount
                + " hidden cases")));
    }

    /**
     * Text the agent's code produced, as a report may show it: printable characters only, and short. Something the
     * code read at run time (the probe holds the hidden inputs) must not travel far through it.
     */
    static String shown(String text) {
        String printable = text.replaceAll("[^\\x20-\\x7E]", "?");
        return printable.length() <= 40 ? printable : printable.substring(0, 40) + "...";
    }

    /**
     * The probe: one line per case, VALUE i ... or ERROR i ..., written by the harness, never by the agent. Every
     * name is fully qualified and nothing is imported, so no class the agent writes can stand in for java.lang.System
     * or for the shop's own classes.
     */
    static String probe(List<VerificationCases.Case> cases) {
        StringBuilder out = new StringBuilder("package harness;\n\npublic final class Probe {\n\n"
                + "    public static void main(java.lang.String[] args) {\n");
        for (int i = 0; i < cases.size(); i++) {
            out.append("        try {\n            java.lang.System.out.println(\"VALUE ").append(i).append(" \" + (")
                    .append(cases.get(i).expression()).append("));\n        } catch (java.lang.Throwable t) {\n")
                    .append("            java.lang.System.out.println(\"ERROR ").append(i)
                    .append(" \" + t.getClass().getName());\n        }\n");
        }
        return out.append("    }\n}\n").toString();
    }

    /**
     * The whole suite with the original tests, for the regression picture. Informational: it is the runner's own
     * report from inside the process under test, so it never decides a verdict.
     */
    public String suiteSummary(Workspaces.Dirs dirs, long millisLeft) {
        try {
            Path check = dirs.task().resolve("check");
            deleteTree(check);
            copyTree(dirs.workspace().resolve("src"), check.resolve("src"));
            copyTree(dirs.base().resolve("test"), check.resolve("test"));
            Sandbox.Result r = sandbox.run(check, argv(""), timeout(millisLeft), owner(dirs));
            return r.output().lines().filter(l -> l.matches("\\d+ passed, \\d+ failed")).findFirst()
                    .orElse(r.unavailable() || r.timedOut() ? "could not run" : "did not compile");
        } catch (IOException | UncheckedIOException | ToolException e) {
            return "could not run";
        }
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
