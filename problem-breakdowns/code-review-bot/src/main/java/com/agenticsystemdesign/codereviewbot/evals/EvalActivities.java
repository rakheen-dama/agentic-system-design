package com.agenticsystemdesign.codereviewbot.evals;

import io.temporal.activity.ActivityInterface;
import java.util.List;

@ActivityInterface
public interface EvalActivities {

    /**
     * Creates the next trials' reviews and returns their ids; empty when all are made or the run's money could run out.
     * Trials made but not finished (a lost attempt) come back first.
     */
    List<String> nextTrials(String runId, int atMost);

    /** A trial whose review failed for good. */
    void giveUp(String reviewId);

    void finish(String runId);
}
