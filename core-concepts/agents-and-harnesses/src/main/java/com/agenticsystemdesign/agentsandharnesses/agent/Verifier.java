package com.agenticsystemdesign.agentsandharnesses.agent;

import com.agenticsystemdesign.agentsandharnesses.sandbox.TestRunner;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolContext;
import org.springframework.stereotype.Component;

/**
 * "status: done" is the model's claim, not evidence. The harness checks it itself: the issue's reproducing test,
 * run alone in a fresh process on the agent's source with the tests as the issue found them, must compute the value
 * the issue expects; the harness does the comparison, outside the code under test.
 * <ul>
 *   <li>VERIFIED: it computes the expected value;</li>
 *   <li>NOT_FIXED: it computes something else, throws, doesn't compile, or doesn't give exactly one answer;</li>
 *   <li>UNVERIFIED: the tests could not run, so nobody knows. The user is told so.</li>
 * </ul>
 * The whole suite runs as well, for the regression picture; that report comes from inside the process under test,
 * so it is shown, never trusted. What no harness can tell apart: a real fix from code written to print the expected
 * value for this one input. Broader tests and the person reviewing the diff can.
 */
@Component
public class Verifier {

    private final TestRunner tests;

    public Verifier(TestRunner tests) {
        this.tests = tests;
    }

    public record Verification(String status, String detail) { }

    public Verification verify(ToolContext ctx) {
        var check = tests.checkValue(ctx.dirs(), ctx.issue().reproducingTest(), ctx.issue().expected(),
                Long.MAX_VALUE);
        if (check.status().equals("UNVERIFIED")) {
            return new Verification(check.status(), check.detail());
        }
        return new Verification(check.status(), check.detail() + "; whole suite, as the runner reports it: "
                + tests.suiteSummary(ctx.dirs(), Long.MAX_VALUE));
    }
}
