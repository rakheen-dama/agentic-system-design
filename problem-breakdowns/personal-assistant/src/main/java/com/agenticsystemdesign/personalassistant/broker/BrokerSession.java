package com.agenticsystemdesign.personalassistant.broker;

import com.agenticsystemdesign.personalassistant.world.World.Busy;
import com.agenticsystemdesign.personalassistant.world.World.CalendarEvent;
import java.time.Instant;
import java.util.List;

/**
 * Port (WP-A): the broker, bound to one user: the only way a cell reaches a connected app, a website or an action.
 * The user is fixed when the session is made (by the trusted plane, from the cell), so nothing a cell passes in can
 * make it act as someone else. The session holds no credential: the broker reads them from the vault for each call.
 */
public interface BrokerSession {

    String userId();

    /** The user's own calendar (a read: no approval). */
    List<CalendarEvent> calendarEvents(Instant from, Instant to);

    /**
     * When {@code person} (a name or email of someone who shares their calendar with the user) is busy.
     *
     * @throws IllegalArgumentException if no such person shares with the user
     */
    List<Busy> freeBusy(String person, Instant from, Instant to);

    /**
     * The egress proxy. A GET to an allowlisted host returns the page, fetched without the user's session; a form
     * submit (any other method) becomes a WEB_FORM action awaiting approval; anything else is refused.
     */
    WebResponse fetch(String taskId, String callId, WebRequest request);

    /** Records an action the agent asked for; the broker decides if it needs the user's approval. */
    ActionView propose(ActionProposal proposal);

    /**
     * @throws IllegalArgumentException if the action isn't this user's
     */
    ActionView status(String actionId);

    /**
     * The task's details changed: every one of its actions still AWAITING_APPROVAL or APPROVED (not yet executing)
     * is VOIDED, each with a conditional UPDATE, so an approval racing this void either lands first (and is voided
     * with it) or finds the action VOIDED. Actions already EXECUTING or settled are returned untouched.
     *
     * @return the task's actions after the void (voided ones and the ones it couldn't touch)
     */
    List<ActionView> voidPending(String taskId, String reason);
}
