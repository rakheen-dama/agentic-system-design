package com.agenticsystemdesign.incidentinvestigationagent.intake;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

/**
 * The monitoring system's alert, as posted to {@code POST /webhooks/alerts}.
 *
 * @param metric the series the alert rule fired on (optional; the timeline check measures the symptom's onset in it,
 *               the service's error ratio when absent)
 */
public record AlertPayload(@JsonProperty("alert_id") String alertId,
                           @JsonProperty("service") String service,
                           @JsonProperty("metric") String metric,
                           @JsonProperty("triggered_at") Instant triggeredAt,
                           @JsonProperty("summary") String summary,
                           @JsonProperty("source_url") String sourceUrl,
                           @JsonProperty("slack_channel") String slackChannel) {

    /** The fields an investigation can't start without, or null if all are there. */
    public String missingField() {
        if (alertId == null || alertId.isBlank()) {
            return "alert_id";
        }
        if (service == null || service.isBlank()) {
            return "service";
        }
        if (triggeredAt == null) {
            return "triggered_at";
        }
        if (summary == null || summary.isBlank()) {
            return "summary";
        }
        if (slackChannel == null || slackChannel.isBlank()) {
            return "slack_channel";
        }
        return null;
    }
}
