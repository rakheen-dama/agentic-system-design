package com.agenticsystemdesign.agentsandharnesses.verify;

import com.agenticsystemdesign.agentsandharnesses.contracts.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxJob;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxResult;
import com.agenticsystemdesign.agentsandharnesses.verify.Checks.Check;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * One verification's scratch folder and the sandbox jobs run in it. Every job is a fresh container over its own
 * folder of sources, which it compiles and runs in its own disk-capped copy: nothing passes from one container to
 * the next but the lines it prints, so nothing one JVM writes reaches the next.
 * <ul>
 *   <li>{@link #compile}: the code on its own, then the probes against only that output, then the original tests
 *       against it. javac runs no code here (no annotation processing), so its exit codes can be trusted, and it
 *       prints only the class files the code compiled to (javac's own messages go to a log in the container).</li>
 *   <li>{@link #passes}: one check in its own JVM, with only its own probe class, compiled again in its own
 *       container from the same sources.</li>
 *   <li>{@link #originals}: the base revision's tests, which the agent can read: they catch mistakes, not malice
 *       (the hidden checks do that).</li>
 * </ul>
 */
final class Workbench implements AutoCloseable {

    enum Status { COMPILED, CODE_DOES_NOT_COMPILE, CHECKS_DO_NOT_COMPILE, TESTS_DO_NOT_COMPILE }

    /**
     * @param codeClasses the class files the code compiled to, relative to its output folder (shop/Checkout.class),
     *                    or null if the list can't be trusted whole (too many classes, or the count printed after it
     *                    is missing or disagrees: the output was cut): the package rule then refuses (fail closed)
     * @param code        the sources, so each later job compiles what it runs in its own container
     */
    record Compiled(Status status, List<String> codeClasses, Map<String, String> code, Map<String, String> tests,
                    List<Check> checks) { }

    /** @param finished false if the run was killed at its time limit */
    record Originals(Set<String> passing, boolean finished) { }

    /** The checks couldn't run for reasons that aren't the code's: the verdict is UNVERIFIED. */
    static final class ChecksCouldNotRun extends RuntimeException {

        ChecksCouldNotRun(String reason) {
            super(reason);
        }
    }

    /** More classes than this and the list isn't printed: the package rule refuses the code. */
    static final int MAX_CLASSES = 500;
    /** javac exits 1 for compile errors; any other failure (killed, crashed, can't write) is not the code's fault. */
    private static final String COMPILE = """
            step() { code=$1; shift; javac -proc:none -encoding UTF-8 "$@" > /tmp/javac.log 2>&1; s=$?; \
                     [ $s -eq 0 ] && return; [ $s -eq 1 ] && exit $code; exit 99; }
            step 21 -cp code -d out/code $(find code -name '*.java')
            n=$(find out/code -type f | wc -l | tr -d ' ')
            [ "$n" -le %d ] && find out/code -type f | sed 's|^out/code/|CLASS |'
            echo "CLASSES $n"
            step 22 -cp out/code -d out/probe $(find probe -name '*.java')
            step 23 -cp out/code -d out/tests $(find tests -name '*.java')
            """.formatted(MAX_CLASSES);
    /** Compiles the code, then $1 (probe or tests) against it, then runs $2 (a class) on both; 98 if javac fails. */
    private static final String COMPILE_AND_RUN = """
            javac -proc:none -encoding UTF-8 -cp code -d out/code $(find code -name '*.java') > /tmp/javac.log 2>&1 \
                || exit 98
            javac -proc:none -encoding UTF-8 -cp out/code -d out/$1 $(find $1 -name '*.java') > /tmp/javac.log 2>&1 \
                || exit 98
            exec java -XX:-UsePerfData -XX:TieredStopAtLevel=1 -cp out/$1:out/code "$2"
            """;
    private static final int JAVAC_FAILED = 98;

    private final Sandbox sandbox;
    private final Path dir;
    private final String label;
    private final long timeoutMillis;
    private int jobs;

    /** @param label the sandbox job label: the same on every attempt, so a retry removes a stale attempt's container */
    Workbench(Sandbox sandbox, Path root, String label, long timeoutMillis) {
        this.sandbox = sandbox;
        this.dir = root.resolve(UUID.randomUUID().toString());
        this.label = label;
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * @param code  source path below the package root (shop/Checkout.java) to content
     * @param tests the original tests, the same way
     */
    Compiled compile(Map<String, String> code, Map<String, String> tests, List<Check> checks) {
        Path job = newJob("compile");
        write(job.resolve("code"), code);
        write(job.resolve("tests"), tests);
        for (int i = 0; i < checks.size(); i++) {
            write(job.resolve("probe"), Map.of(Probe.PACKAGE + "/" + Probe.className(i) + ".java",
                    Probe.source(i, checks.get(i).expression())));
        }
        SandboxResult run = run(job, List.of("sh", "-c", COMPILE));
        if (run.timedOut()) {
            throw new ChecksCouldNotRun("compiling took longer than the sandbox's limit");
        }
        Status status = switch (run.exitCode()) {
            case 0 -> Status.COMPILED;
            case 21 -> Status.CODE_DOES_NOT_COMPILE;
            case 22 -> Status.CHECKS_DO_NOT_COMPILE;
            case 23 -> Status.TESTS_DO_NOT_COMPILE;
            default -> throw new ChecksCouldNotRun("the compile step exited with " + run.exitCode());
        };
        return new Compiled(status, classList(run.output()), Map.copyOf(code), Map.copyOf(tests),
                List.copyOf(checks));
    }

    /**
     * The class files the compile job listed, only if the list is whole: its count line follows it, says how many
     * there are, and is at most {@link #MAX_CLASSES}. Anything else (a cut output, a missing count) is null, so the
     * package rule refuses: a stand-in class can't hide by falling off the end of the output.
     */
    static List<String> classList(String output) {
        List<String> classes = output.lines().filter(line -> line.startsWith("CLASS "))
                .map(line -> line.substring("CLASS ".length())).toList();
        List<String> counts = output.lines().filter(line -> line.startsWith("CLASSES ")).toList();
        if (counts.size() != 1 || !counts.getFirst().matches("CLASSES \\d{1,9}")) {
            return null;
        }
        int count = Integer.parseInt(counts.getFirst().substring("CLASSES ".length()));
        return count <= MAX_CLASSES && count == classes.size() ? classes : null;
    }

    /** Runs check {@code index} in its own JVM; the harness, not the probe, compares the value. */
    boolean passes(Compiled compiled, int index, String expected) {
        Path job = newJob("check-" + index);
        write(job.resolve("code"), compiled.code());
        String probe = Probe.className(index);
        write(job.resolve("probe"), Map.of(Probe.PACKAGE + "/" + probe + ".java",
                Probe.source(index, compiled.checks().get(index).expression())));
        SandboxResult run = run(job, List.of("sh", "-c", COMPILE_AND_RUN, "sh", "probe", Probe.PACKAGE + "." + probe));
        return Probe.valueIn(run).filter(expected::equals).isPresent();
    }

    /** Runs the original tests; their classes come first, so no class the agent names shop.Tests replaces them. */
    Originals originals(Compiled compiled) {
        Path job = newJob("originals");
        write(job.resolve("code"), compiled.code());
        write(job.resolve("tests"), compiled.tests());
        SandboxResult run = run(job, List.of("sh", "-c", COMPILE_AND_RUN, "sh", "tests", "shop.Tests"));
        Set<String> passing = new HashSet<>();
        Set<String> failing = new HashSet<>();
        run.output().lines().forEach(line -> {
            if (line.startsWith("PASS ")) {
                passing.add(line.substring(5).strip());
            } else if (line.startsWith("FAIL ")) {
                failing.add(line.substring(5).split(":", 2)[0].strip());
            }
        });
        passing.removeAll(failing);
        return new Originals(Set.copyOf(passing), !run.timedOut() && run.exitCode() != JAVAC_FAILED);
    }

    private SandboxResult run(Path job, List<String> command) {
        return sandbox.run(new SandboxJob(label, job.toString(), command, timeoutMillis));
    }

    private Path newJob(String name) {
        try {
            return Files.createDirectories(dir.resolve("%02d-%s".formatted(++jobs, name)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(Path root, Map<String, String> files) {
        try {
            Files.createDirectories(root);
            for (var file : files.entrySet()) {
                Path target = root.resolve(file.getKey()).normalize();
                if (!target.startsWith(root)) {
                    throw new IllegalArgumentException("not a relative path: " + file.getKey());
                }
                Files.createDirectories(target.getParent());
                Files.writeString(target, file.getValue());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Best effort: a scratch folder left behind costs disk, never a verdict. */
    @Override
    public void close() {
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        } catch (IOException | UncheckedIOException e) {
            // left for the next clean of build/
        }
    }
}
