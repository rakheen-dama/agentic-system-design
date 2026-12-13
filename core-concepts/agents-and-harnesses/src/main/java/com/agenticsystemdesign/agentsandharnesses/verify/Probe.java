package com.agenticsystemdesign.agentsandharnesses.verify;

import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxResult;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * The probe: one small program per check, written by the harness, never by the agent, run in its own JVM. It
 * evaluates one expression against the agent's compiled code and prints one line, {@code RESULT <base64 value>} or
 * {@code THREW}. The expected value never enters the sandbox: the harness compares.
 * <p>
 * Code under test shares the probe's JVM, so it can print anything, swap {@code System.out} or exit. The harness
 * accepts exactly one result line and a clean exit, so the most it can forge is a value it already knows: the
 * issue's own case, which the agent can read anyway. A hidden case comes out right only if the code computes it.
 * Every name in the probe is fully qualified and nothing is imported, so no class the agent writes can stand in for
 * {@code java.lang.System} or the shop's classes ({@link PackageRule} refuses the ones that could).
 */
final class Probe {

    /** The probe's package. The agent's classes may not use it, or any type named like it. */
    static final String PACKAGE = "harness";

    private Probe() {
    }

    static String className(int index) {
        return "Probe" + index;
    }

    static String source(int index, String expression) {
        return """
                package %s;

                /** Written by the harness for one check. */
                public final class %s {

                    public static void main(java.lang.String[] args) {
                        java.lang.String line;
                        try {
                            java.lang.Object value = (%s);
                            line = "RESULT " + java.util.Base64.getEncoder().encodeToString(
                                    java.lang.String.valueOf(value).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        } catch (java.lang.Throwable t) {
                            line = "THREW";
                        }
                        java.lang.System.out.println(line);
                    }
                }
                """.formatted(PACKAGE, className(index), expression);
    }

    /** The value the probe reported, if it ran to a clean exit and printed exactly one result line. */
    static Optional<String> valueIn(SandboxResult run) {
        List<String> lines = run.output().lines().filter(l -> l.startsWith("RESULT ") || l.equals("THREW")).toList();
        if (run.timedOut() || run.exitCode() != 0 || lines.size() != 1 || lines.getFirst().equals("THREW")) {
            return Optional.empty();
        }
        try {
            byte[] value = Base64.getDecoder().decode(lines.getFirst().substring("RESULT ".length()));
            return Optional.of(new String(value, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
