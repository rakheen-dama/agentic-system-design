package com.agenticsystemdesign.supportagent.handoff;

import java.time.Duration;

/**
 * What the support platform says about a case's place in the human queue.
 *
 * @param waitEstimate only when the platform has a reliable one; null otherwise (the harness then says so, and the
 *                     agent must not invent a time)
 */
public record QueueStatus(String ticketId, String status, Integer position, Duration waitEstimate, String repId) { }
