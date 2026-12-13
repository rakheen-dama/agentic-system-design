package com.agenticsystemdesign.evals.evalset;

/**
 * One test case: the customer's message, the world it happens in, and what a correct run does. Immutable once
 * admitted: changing anything makes a new version of the case.
 *
 * @param customerId who is asking (the session's customer)
 */
public record EvalCase(String caseId, Category category, String customerId, String message, Fixture fixture,
                       Expected expected) {

    /**
     * Refuses a case that can't be graded or run: one without a world (a fixture with its date) or without an
     * expected outcome and its action. Checked before admission; the cases table checks it again.
     *
     * @throws IllegalArgumentException naming what is missing
     */
    public void requireAdmissible() {
        if (fixture == null || fixture.asOf() == null) {
            throw new IllegalArgumentException("case " + caseId + " has no fixture (its world and date)");
        }
        if (expected == null || expected.action() == null) {
            throw new IllegalArgumentException("case " + caseId + " has no expected outcome (at least its action)");
        }
    }
}
