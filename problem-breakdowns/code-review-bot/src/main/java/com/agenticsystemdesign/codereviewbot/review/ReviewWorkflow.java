package com.agenticsystemdesign.codereviewbot.review;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.time.Duration;

/** One review, from the saved request to the posted outcome. Its workflow id is the review's id. */
@WorkflowInterface
public interface ReviewWorkflow {

    String TASK_QUEUE = "reviews";

    /** Frozen when the review starts, so a restart with other settings doesn't change a review under way. */
    record Limits(Duration softTime, Duration hardTime, int maxReviewerSteps, int maxVerifierSteps,
                  int repairLimit) {

        public static Limits of(AgentProperties.Limits l) {
            return new Limits(l.softTime(), l.hardTime(), l.maxReviewerCalls(), l.maxVerifierSteps(), l.repairLimit());
        }
    }

    @WorkflowMethod
    Outcome review(String reviewId, Limits limits);
}
