package com.agenticsystemdesign.codereviewbot.review;

import com.agenticsystemdesign.codereviewbot.sandbox.Experiment;
import com.agenticsystemdesign.codereviewbot.sandbox.ExperimentResult;
import io.temporal.activity.ActivityInterface;
import java.util.List;

/** The steps of a review. Each saves what it did under a key of its own, so a repeated attempt finds it. */
@ActivityInterface
public interface ReviewActivities {

    /** Where a loop stands after a step. */
    enum State {
        /** Go on. */
        CONTINUE,
        /** The model made an unusable call: go on, but count it. */
        MISTAKE,
        /** The verifier asked for an experiment: run it, then {@link #recordExperiment} before the next step. */
        EXPERIMENT,
        /** The model concluded. */
        DONE,
        /** It can't go on: no budget, no room, or no model. */
        STOPPED
    }

    /** Pins the commits and brings the code graph up to date. */
    void prepare(String reviewId);

    /**
     * One model call and the tools it asked for.
     *
     * @param finding  0 for the reviewer, else the finding this verifier works on
     * @param conclude the loop is out of time or steps: only the concluding tool is answered
     */
    State step(String reviewId, int finding, int step, boolean conclude);

    /** The experiment this step asked for. */
    Experiment experiment(String reviewId, int finding, int step);

    /** Saves what it showed and tells the verifier. */
    void recordExperiment(String reviewId, int finding, int step, ExperimentResult result);

    /** The findings the reviewer reported. */
    List<Integer> findings(String reviewId);

    /** Gives every finding a verdict: UNRESOLVED if its verifier never gave one. Returns how many are SUPPORTED. */
    int settleVerdicts(String reviewId);

    /** Refuses every further model call of this review. */
    void closeBudget(String reviewId);
}
