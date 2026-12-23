package com.agenticsystemdesign.codereviewbot.sandbox;

import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import io.temporal.activity.ActivityInterface;

/** The sandbox's one job. It reads the code by commit and keeps nothing: the review's worker saves the result. */
@ActivityInterface
public interface ExperimentActivities {

    String TASK_QUEUE = "sandbox";

    /** Runs the check on one revision. */
    Run run(Experiment experiment, Side revision);
}
