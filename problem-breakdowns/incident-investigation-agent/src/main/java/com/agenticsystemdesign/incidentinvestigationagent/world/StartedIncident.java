package com.agenticsystemdesign.incidentinvestigationagent.world;

import java.time.Instant;

/**
 * An incident now running in a realm, and the alert the monitoring system would send for it (the demo posts it to
 * the webhook).
 */
public record StartedIncident(String realm, String scenario, Instant alertAt, String alertId, String service,
                              String summary, String sourceUrl, String slackChannel) { }
