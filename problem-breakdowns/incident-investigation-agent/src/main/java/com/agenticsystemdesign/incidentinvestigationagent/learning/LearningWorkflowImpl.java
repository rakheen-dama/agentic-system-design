package com.agenticsystemdesign.incidentinvestigationagent.learning;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/** A hit teaches a note, a miss a CANDIDATE case; each step retried, the run started again on the next start. */
public class LearningWorkflowImpl implements LearningWorkflow {

    /** The note is a model call (it heartbeats); a step out of attempts fails the run, retried on the next start. */
    private final LearningActivities learning = Workflow.newActivityStub(LearningActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofMinutes(5))
                    .setHeartbeatTimeout(Duration.ofSeconds(30))
                    .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(10)
                            .setMaximumInterval(Duration.ofMinutes(1)).build())
                    .build());

    @Override
    public void learn(String investigationId) {
        if (learning.agentNamedIt(investigationId)) {
            learning.writeNote(investigationId);
        } else {
            learning.promote(investigationId);
        }
    }
}
