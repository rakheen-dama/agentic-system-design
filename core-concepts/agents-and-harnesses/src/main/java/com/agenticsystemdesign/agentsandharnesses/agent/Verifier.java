package com.agenticsystemdesign.agentsandharnesses.agent;

import com.agenticsystemdesign.agentsandharnesses.sandbox.TestRunner;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolContext;
import org.springframework.stereotype.Component;

/**
 * "status: done" is the model's claim, not evidence. The harness checks it itself: the issue's own case and hidden
 * cases the agent never sees (VerificationCases), each evaluated by a probe the harness writes, in a fresh process,
 * against the agent's source; the harness compares every value.
 * <ul>
 *   <li>VERIFIED: every case computes the expected value;</li>
 *   <li>NOT_FIXED: a case computes something else, throws, doesn't compile, or doesn't give exactly one answer;</li>
 *   <li>UNVERIFIED: the check could not run, or there was no time left. The user is told so.</li>
 * </ul>
 * The whole suite runs as well, for the regression picture: that report comes from inside the process under test,
 * so it is shown, never trusted. VERIFIED is still not proof of general correctness: it is the issue's case plus a
 * few inputs the agent couldn't see. Broader tests and the person reviewing the diff do the rest.
 */
@Component
public class Verifier {

    private final TestRunner tests;
    private final VerificationCases cases;

    public Verifier(TestRunner tests, VerificationCases cases) {
        this.tests = tests;
        this.cases = cases;
    }

    public record Verification(String status, String detail) { }

    /** The cases only: what an approval request shows. Bounded by the run's remaining time. */
    public Verification checkCases(ToolContext ctx) {
        var check = tests.checkCases(ctx.dirs(), cases.forIssue(ctx.issue().id()), ctx.millisLeft());
        return new Verification(check.status(), check.detail());
    }

    /** The cases, then the suite's own report for the regression picture, if there is time left for it. */
    public Verification verify(ToolContext ctx) {
        Verification v = checkCases(ctx);
        if (v.status().equals("UNVERIFIED")) {
            return v;
        }
        return new Verification(v.status(), v.detail() + "; whole suite, as the runner reports it: "
                + tests.suiteSummary(ctx.dirs(), ctx.millisLeft()));
    }
}
