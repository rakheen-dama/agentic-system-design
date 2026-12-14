package com.agenticsystemdesign.incidentinvestigationagent.notify;

/**
 * What one turn of the update loop did.
 *
 * @param findingsVersion the findings version the responders have now seen
 * @param updateSeq       the update posted, or null
 */
public record UpdateResult(boolean posted, int findingsVersion, Integer updateSeq) { }
