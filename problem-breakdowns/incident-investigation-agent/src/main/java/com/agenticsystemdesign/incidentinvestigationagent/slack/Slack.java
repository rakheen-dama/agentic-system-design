package com.agenticsystemdesign.incidentinvestigationagent.slack;

import java.util.List;
import java.util.Map;

/**
 * Where responders read the investigation. Guarantee (with WP-C's notifier): each update is posted once, because
 * every post carries its update id in {@code metadata} and a retry reads the thread back first.
 */
public interface Slack {

    /** Posts a message (into a thread when {@code threadTs} isn't null); returns its ts. */
    String post(String channel, String threadTs, String text, Map<String, String> metadata);

    /** The thread's messages, the first one included, oldest first. */
    List<SlackMessage> replies(String channel, String threadTs);
}
