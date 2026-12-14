package com.agenticsystemdesign.personalassistant.broker;

import java.util.List;

/**
 * Port (WP-A): the trusted plane's permission system. It holds the actions and the vault; cells reach it only through
 * a {@link BrokerSession} bound to their user. The user's decisions arrive here from the front door
 * ({@code POST /approvals/{id}}), never from a cell: the agent can't approve its own request.
 */
public interface Broker {

    /** A session bound to {@code userId} (the trusted plane makes it for the user's cell). */
    BrokerSession sessionFor(String userId);

    /**
     * The user's decision on a card. Approval names the binding hash the card showed: if the action changed (or was
     * voided) since, nothing moves.
     *
     * @throws ApprovalConflictException if the action is no longer AWAITING_APPROVAL with that hash
     * @throws IllegalArgumentException  if the action isn't this user's
     */
    ActionView decide(String userId, String actionId, boolean approve, String bindingHash);

    /** The user's actions awaiting approval or UNKNOWN (the cards the client shows), oldest first. */
    List<ActionView> open(String userId);

    /**
     * @throws IllegalArgumentException if the action isn't this user's
     */
    ActionView get(String userId, String actionId);

    /**
     * The user settles an UNKNOWN action: it happened (DONE) or it didn't (APPROVED again: the executor retries).
     *
     * @throws ApprovalConflictException if the action isn't UNKNOWN
     */
    ActionView resolveUnknown(String userId, String actionId, boolean happened);
}
