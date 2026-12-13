package com.agenticsystemdesign.evals.run;

import com.agenticsystemdesign.evals.evalset.Split;
import java.util.List;

/**
 * What to run: which agent versions, on which of the active cases, how many times, graded how, for how much.
 *
 * @param versions  version names from versions.yaml; the first is usually the baseline
 * @param trials    per (version, case); null: {@code evals.run.trials}
 * @param splits    only cases in these splits; null or empty: both
 * @param caseIds   only these cases; null or empty: every active case
 * @param judge     grade the judge checks too (after every trial has run); false or null: code checks only
 * @param budgetUsd the run's cap; null: {@code evals.run.budget-usd}
 */
public record RunSpec(String name, List<String> versions, Integer trials, List<Split> splits, List<String> caseIds,
                      Boolean judge, Double budgetUsd) {

    public RunSpec {
        versions = versions == null ? List.of() : List.copyOf(versions);
        splits = splits == null ? List.of() : List.copyOf(splits);
        caseIds = caseIds == null ? List.of() : List.copyOf(caseIds);
        judge = Boolean.TRUE.equals(judge);
    }
}
