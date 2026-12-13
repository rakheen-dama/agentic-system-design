package com.agenticsystemdesign.supportagent.handoff;

import java.util.List;
import java.util.Optional;

/**
 * Port (WP5): the retailer's existing support platform: a queue of cases waiting for a person, and assignment. The
 * case itself (messages, actions) stays where it is; a ticket links to it.
 *
 * <p>Laptop stand-in: a fake over {@code support_tickets}.
 */
public interface SupportPlatform {

    /** Queues the case, or returns its open ticket (one open ticket per case). */
    QueueStatus enqueue(String caseId, String reason, String summary);

    Optional<QueueStatus> status(String caseId);

    /** The rep takes the case (ticket ASSIGNED). */
    QueueStatus assign(String caseId, String repId);

    /** The rep hands the case back to the agent (ticket RELEASED). */
    void release(String caseId, String repId);

    /** Open tickets, oldest first. */
    List<Ticket> queue();
}
