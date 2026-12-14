package com.agenticsystemdesign.incidentinvestigationagent.slack;

import java.time.Instant;
import java.util.Map;

/**
 * A message in a channel or a thread.
 *
 * @param threadTs the thread's first message, or null for a top-level message
 * @param metadata machine-readable data posted with the message (the update id, so a retry can find its post)
 */
public record SlackMessage(String channel, String ts, String threadTs, String text, Map<String, Object> metadata,
                           Instant createdAt) { }
