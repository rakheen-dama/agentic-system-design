package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * The {@code ApplicationFailure} types activities throw and workflows read, in one place: a retry policy's
 * do-not-retry list and the workflow's decisions name these, never a JDK exception class.
 */
public final class FailureTypes {

    /** No model attempt fits in what is left of the budget. Final: the run stops with BUDGET. */
    public static final String BUDGET_EXHAUSTED = "BudgetExhausted";
    /** The provider refused the request the harness built (schema, size, an unbounded reply). Final. */
    public static final String MODEL_BAD_REQUEST = "ModelBadRequest";
    /**
     * The model wrote a tool call its provider couldn't parse. Charged like any failed attempt and final for it: the
     * workflow tells the model and takes the turn again, counting it as a failed call toward the repair limit.
     */
    public static final String MODEL_TOOL_CALL_MALFORMED = "ModelToolCallMalformed";
    /** A model call failed in a way another attempt may fix (5xx, a timeout, the database). */
    public static final String MODEL_CALL_FAILED = "ModelCallFailed";
    /** A seq the workflow chose already holds a message of another kind. Final. */
    public static final String RECORD_CONFLICT = "RunRecordConflict";
    /**
     * The harness itself is wrong (a missing price, task, snapshot or revision; a tree that can't be rebuilt): every
     * attempt would fail the same way. Final.
     */
    public static final String HARNESS_BUG = "HarnessBug";
    /** A stored snapshot no longer hashes to its name. Final: nothing is published. */
    public static final String SNAPSHOT_MISMATCH = "SnapshotMismatch";
    /** Every slot of the requester is taken. Retried without limit: the run waits. */
    public static final String NO_FREE_SLOT = "NoFreeSlot";

    private FailureTypes() {
    }
}
