package com.agenticsystemdesign.incidentinvestigationagent.learning;

import io.temporal.activity.ActivityInterface;

/** What learning does outside its workflow. Every method is safe to retry: each output is written once. */
@ActivityInterface(namePrefix = "Learning")
public interface LearningActivities {

    /** Whether the report named the cause the responder confirmed. */
    boolean agentNamedIt(String investigationId);

    /** The note of what helped (a model call), once per confirmation. */
    void writeNote(String investigationId);

    /** The preserved window as a CANDIDATE eval case, once per investigation. */
    void promote(String investigationId);
}
