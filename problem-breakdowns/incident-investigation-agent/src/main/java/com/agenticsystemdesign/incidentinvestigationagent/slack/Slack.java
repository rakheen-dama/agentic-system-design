package com.agenticsystemdesign.incidentinvestigationagent.slack;

import java.util.List;
import java.util.Map;

/**
 * Where responders read the investigation. Guarantee (with the notifier): each update is posted once, because every
 * post carries its update id in {@code metadata} ({@code event_type}, {@code event_payload}, as Slack's message
 * metadata) and a retry reads the thread (or, for a thread's first message, the channel) back first.
 */
public interface Slack {

    /** Posts a message (into a thread when {@code threadTs} isn't null); returns its ts. */
    String post(String channel, String threadTs, String text, Map<String, Object> metadata);

    /** The thread's messages, the first one included, oldest first ({@code conversations.replies}). */
    List<SlackMessage> replies(String channel, String threadTs);

    /** The channel's latest top-level messages, newest first ({@code conversations.history}). */
    List<SlackMessage> history(String channel, int limit);
}
