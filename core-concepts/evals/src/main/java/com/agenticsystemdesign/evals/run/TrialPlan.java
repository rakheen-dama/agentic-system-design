package com.agenticsystemdesign.evals.run;

import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.run.EvalRun.FrozenCase;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Every trial a run must record, in a stable order. The runner is level-triggered: it never remembers where it
 * was, it asks which planned keys have no row yet and runs those. A crash mid-trial leaves no row, so that trial
 * runs again; a recorded trial is never redone.
 *
 * <p>The order is trial number first, then case, then version: if the budget stops a run early, every version
 * has run the same cases the same number of times so far.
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
