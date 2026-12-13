package com.agenticsystemdesign.evals.run;

import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.run.EvalRun.FrozenCase;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Every trial a run must record. Level-triggered: the runner runs the planned keys with no row, so a crash
 * mid-trial reruns that trial and a recorded one is never redone. Ordered trial number, case, version: a run the
 * budget stops early has run every version on the same cases the same number of times.
 */
public record TrialPlan(List<TrialKey> keys) {

    public TrialPlan {
        keys = List.copyOf(keys);
    }

    public static TrialPlan of(EvalRun run) {
        List<TrialKey> keys = new ArrayList<>();
        for (int trial = 1; trial <= run.trials(); trial++) {
            for (FrozenCase c : run.cases()) {
                for (SystemVersion v : run.versions()) {
                    keys.add(new TrialKey(run.runId(), v.id(), c.caseId(), trial));
                }
            }
        }
        return new TrialPlan(keys);
    }

    /** The planned keys with no recorded trial, in plan order. */
    public List<TrialKey> missing(Set<TrialKey> recorded) {
        return keys.stream().filter(k -> !recorded.contains(k)).toList();
    }
}
