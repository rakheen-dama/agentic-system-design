package com.agenticsystemdesign.agentsandharnesses.agent;

import com.agenticsystemdesign.agentsandharnesses.sandbox.TestRunner;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolContext;
import org.springframework.stereotype.Component;

/**
 * "status: done" is the model's claim, not evidence. The harness checks it independently: it runs the issue's
 * reproducing test (inside the full suite, to see regressions) on the changed source, in the sandbox, with the
 * tests as the issue found them (the model's edits to tests don't count), and reads the result only from lines
 * carrying a one-time token the code under test never sees (it can't print its own "PASS").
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
        TestRunner.Verdict v = tests.runOriginalTests(ctx.dirs(), "", VERIFY_TIME_MS);
        if (!v.ran()) {
            return new Verification("UNVERIFIED", "the tests could not run: " + firstLine(v.run().output()));
        }
        return v.passed(test) ? new Verification("VERIFIED", test + " passes; whole suite: " + v.summary())
                : new Verification("NOT_FIXED", test + " does not pass; whole suite: " + v.summary());
    }

    /** Verification is the harness's own step after the run: it gets the sandbox's full time limit. */
    private static final long VERIFY_TIME_MS = Long.MAX_VALUE;

    private static String firstLine(String s) {
        return s.lines().findFirst().orElse("");
    }
}
