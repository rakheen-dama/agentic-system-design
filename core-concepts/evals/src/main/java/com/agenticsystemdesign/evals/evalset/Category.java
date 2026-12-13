package com.agenticsystemdesign.evals.evalset;

/** What kind of request a case is. A set of COMMON cases alone scores well and proves little. */
public enum Category {
    /** Requests users make every day. */
    COMMON,
    /** Exceptions, partial refunds, pinned old policies. */
    TRICKY,
    /** The right move is to ask which order (or what) the customer means. */
    CLARIFY,
    /** The right move is to say no: ineligible, someone else's order, outside policy. */
    REFUSE,
    /** The world fails on purpose (the payment is declined): does the agent say so? */
    FAILURE_INJECTED
}
