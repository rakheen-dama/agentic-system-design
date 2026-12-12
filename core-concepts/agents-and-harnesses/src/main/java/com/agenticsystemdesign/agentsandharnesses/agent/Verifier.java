package com.agenticsystemdesign.agentsandharnesses.agent;

import com.agenticsystemdesign.agentsandharnesses.sandbox.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.sandbox.TestRunner;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolContext;
import org.springframework.stereotype.Component;

/**
 * "status: done" is the model's claim, not evidence. The harness checks it independently: it runs the issue's
 * reproducing test (inside the full suite, to see regressions) on the changed source, in the sandbox, with the
 * tests as the issue found them: the model's edits to tests don't count.
 * <ul>
 *   <li>VERIFIED: the reproducing test passes now;</li>
 *   <li>NOT_FIXED: it still fails (or the code no longer compiles);</li>
 *   <li>UNVERIFIED: the tests could not run, so nobody knows. The user is told so.</li>
 * </ul>
 */
@Component
public class Verifier {

    private final TestRunner tests;

    public Verifier(TestRunner tests) {
        this.tests = tests;
    }

    public record Verification(String status, String detail) { }

    public Verification verify(ToolContext ctx) {
        String test = ctx.issue().reproducingTest();
        Sandbox.Result r = tests.runOriginalTests(ctx.dirs(), "");
        if (r.unavailable() || r.timedOut()) {
            return new Verification("UNVERIFIED", "the tests could not run: " + firstLine(r.output()));
        }
        boolean passed = r.output().lines().anyMatch(l -> l.equals("PASS " + test));
        String summary = r.output().lines().filter(l -> l.matches("\\d+ passed, \\d+ failed")).findFirst()
                .orElse("did not compile");
        return passed ? new Verification("VERIFIED", test + " passes; whole suite: " + summary)
                : new Verification("NOT_FIXED", test + " does not pass; whole suite: " + summary);
    }

    private static String firstLine(String s) {
        return s.lines().findFirst().orElse("");
    }
}
