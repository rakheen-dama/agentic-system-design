package com.agenticsystemdesign.evals.evalset;

/**
 * One test case: the customer's message, the world it happens in, and what a correct run does. Immutable once
 * admitted: changing anything makes a new version of the case.
 *
 * @param customerId who is asking (the session's customer)
 */
public record EvalCase(String caseId, Category category, String customerId, String message, Fixture fixture,
                       Expected expected) { }
