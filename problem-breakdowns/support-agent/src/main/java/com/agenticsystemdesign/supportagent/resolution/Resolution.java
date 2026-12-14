package com.agenticsystemdesign.supportagent.resolution;

import java.util.List;

/**
 * Port (WP3): the Resolution Service. It owns the amount and the permission to act; the model only proposes.
 *
 * <p>Guarantees: a check is bound to the customer, the case, the item, the amount (from the order line) and the
 * policy version it was decided under, and expires; {@code requestIssue} takes only a check id; money moves only for
 * an action confirmed with the matching binding hash (and approved by a rep when HIGH risk); a submission carries the
 * action id as its idempotency key, and an outcome that can't be learned safely becomes REVIEW, never a resend.
 */
public interface Resolution {

    /** check_refund: decides and records, never moves money. May call the policy judge. */
    ActionView checkRefund(CheckRequest request);

    /**
     * issue_refund: rechecks live order state and moves an ELIGIBLE, unexpired check of this case and customer to
     * AWAITING_CONFIRMATION with its binding hash. Refuses (IllegalArgumentException with a reason for the model)
     * anything else.
     */
    ActionView requestIssue(String caseId, String customerId, String checkId);

    /**
     * The customer confirmed the card. Accepted only if {@code bindingHash} matches. Moves the action to SUBMITTING
     * (exposure reserved) or AWAITING_REP_APPROVAL (HIGH risk, the monthly exposure is spent, or a support specialist
     * owns the case: then the money waits for them).
     */
    ActionView confirm(String caseId, String customerId, String actionId, String bindingHash, boolean personOwnsCase);

    /** {@link #confirm(String, String, String, String, boolean)} while the agent handles the case. */
    default ActionView confirm(String caseId, String customerId, String actionId, String bindingHash) {
        return confirm(caseId, customerId, actionId, bindingHash, false);
    }

    /** The customer declined the card. */
    ActionView decline(String caseId, String customerId, String actionId);

    /**
     * A support specialist took the case while this confirmed refund was still waiting to be sent: SUBMITTING (not yet
     * sent) becomes AWAITING_REP_APPROVAL and its exposure is released, so it moves only if the rep approves. A refund
     * already sent is left to finish (the rep sees its result). Safe to call again.
     */
    ActionView holdForPerson(String actionId);

    /**
     * The harness couldn't finish submitting this action (its retries ran out): SUBMITTING or PENDING becomes REVIEW,
     * so a person checks commerce before anything else happens. The exposure stays reserved: money may have moved.
     */
    ActionView markForReview(String actionId, String detail);

    /**
     * A rep approves (to SUBMITTING; a person decided, so the exposure ledger is skipped, but the refund still counts
     * toward the 30-day count) or rejects a held action.
     */
    ActionView repDecide(String caseId, String repId, String actionId, boolean approve, String note);

    /**
     * Submits a SUBMITTING action to commerce with its idempotency key, or learns what happened to an earlier
     * submission. Safe to call again: it never sends a second refund for one action.
     *
     * @throws com.agenticsystemdesign.supportagent.commerce.CommerceUnavailableException when the outcome is unknown
     *         and may be learned by retrying (the dedupe endpoint)
     */
    ActionView submit(String actionId);

    /** For a PENDING action: asks commerce for the operation's status. */
    ActionView refresh(String actionId);

    ActionView view(String actionId);

    /** This case's actions, oldest first: the live status the context assembler shows the model every turn. */
    List<ActionView> forCase(String caseId);

    /** The customer's checks and refunds on other cases, newest first: the preloaded support history. */
    List<PastCase> pastCases(String customerId, String excludingCaseId, int limit);
}
