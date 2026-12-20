package com.agenticsystemdesign.reflection.version;

/** Why a run ended. Each reason has a status, and only one of them says that nobody needs to look. */
public enum StopReason {

    /** No known problem. That isn't the same as correct: a fault the critic missed goes out. */
    PASSED(Status.PASSED),
    /** Something is open, but nothing a reviser could act on: a missing review, or an accusation without proof. */
    NOTHING_TO_FIX(Status.NEEDS_A_PERSON),
    /** Two revisions in a row were no better than the version they came from. */
    NO_IMPROVEMENT(Status.NEEDS_A_PERSON),
    ROUND_CAP(Status.NEEDS_A_PERSON),
    /** The gateway refused a call before it was sent: the run's budget, its step cap or the context window. */
    LIMIT(Status.NEEDS_A_PERSON),
    /** A call was sent and gave no reply, after the last retry the run could afford. */
    MODEL_FAILED(Status.NEEDS_A_PERSON);

    public enum Status { PASSED, NEEDS_A_PERSON }

    private final Status status;

    StopReason(Status status) {
        this.status = status;
    }

    public Status status() {
        return status;
    }
}
