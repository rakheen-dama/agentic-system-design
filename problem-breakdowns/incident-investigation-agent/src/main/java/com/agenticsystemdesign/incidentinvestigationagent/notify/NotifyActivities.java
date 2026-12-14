package com.agenticsystemdesign.incidentinvestigationagent.notify;

import io.temporal.activity.ActivityInterface;

/**
 * Responders' side, running beside the investigation. Guarantee (WP-C): each update is a row first and is posted
 * once (the post carries the update id; a retry reads the thread back); a heartbeat costs no model call.
 */
@ActivityInterface(namePrefix = "Notify")
public interface NotifyActivities {

    /** The first message, from the preload alone (no model call needed). */
    UpdateResult initialAssessment(String investigationId);

    /** If findings changed since {@code lastVersion}, asks the summarizer whether they are worth a post. */
    UpdateResult maybeUpdate(String investigationId, int lastVersion);

    /** "Still investigating", without a model call. */
    UpdateResult heartbeat(String investigationId);

    /** Saves and posts the report. */
    void finalReport(String investigationId, ReportInput report);
}
