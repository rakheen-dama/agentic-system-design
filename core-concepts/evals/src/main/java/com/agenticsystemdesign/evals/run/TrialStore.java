package com.agenticsystemdesign.evals.run;

import java.util.List;

/** Finished, graded trials of a run, for comparisons and reports. */
public interface TrialStore {

    List<GradedTrial> graded(String runId);
}
