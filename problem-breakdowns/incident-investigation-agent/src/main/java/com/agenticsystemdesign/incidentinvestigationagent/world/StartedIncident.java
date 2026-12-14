package com.agenticsystemdesign.incidentinvestigationagent.world;

import java.time.Instant;

/**
 * An incident now running in a realm, and the alert the monitoring system would send for it (the demo posts it to
 * the webhook).
 *
 * @param metric the series the alert fired on
 */
public record StartedIncident(String realm, String scenario, Instant alertAt, String alertId, String service,
                              String metric, String summary, String sourceUrl, String slackChannel) { }
