package com.agenticsystemdesign.incidentinvestigationagent.learning;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * Learning from one confirmation ({@code learn-<investigation>}) on queue {@code investigations}. Guarantee: started
 * once per confirmation, its steps retried by Temporal (a transient failure no longer waits for a restart), and each
 * output written once (one note per confirmation, case id from the investigation).
 */
@WorkflowInterface
public interface LearningWorkflow {

    static String id(String investigationId) {
        return "learn-" + investigationId;
    }

    @WorkflowMethod
    void learn(String investigationId);
}
