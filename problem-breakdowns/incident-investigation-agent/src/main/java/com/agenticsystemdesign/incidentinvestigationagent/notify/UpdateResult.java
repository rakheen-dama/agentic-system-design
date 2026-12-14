package com.agenticsystemdesign.incidentinvestigationagent.notify;

/**
 * What one turn of the update loop did.
 *
 * @param findingsVersion the findings version the responders have now seen
 */
public record UpdateResult(boolean posted, int findingsVersion) { }
