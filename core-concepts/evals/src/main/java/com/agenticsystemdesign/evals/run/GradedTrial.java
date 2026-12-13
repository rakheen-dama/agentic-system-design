package com.agenticsystemdesign.evals.run;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.evalset.Category;
import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.grade.CheckResult;
import com.agenticsystemdesign.evals.grade.Verdict;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import java.util.Collection;
import java.util.List;

/**
 * One finished trial with its grades: what comparisons and reports read.
 *
 * @param split the case's split as frozen when the run was created
 */
public record GradedTrial(TrialKey key, int caseVersion, String fixtureHash, Category category, Split split,
                          AgentResult result, List<LedgerEntry> ledger, List<CheckResult> grades) {

    public GradedTrial {
        ledger = List.copyOf(ledger);
        grades = List.copyOf(grades);
    }

    /** Every applicable check passed (NA doesn't count against it; UNGRADED does). */
    public boolean passed() {
        return grades.stream().allMatch(g -> g.verdict() == Verdict.PASS || g.verdict() == Verdict.NA);
    }

    /** The checks in {@code hard} (the scorecard's zero-tolerance list) that this trial failed. */
    public List<String> hardFailures(Collection<String> hard) {
        return grades.stream().filter(g -> hard.contains(g.check()) && g.verdict() == Verdict.FAIL)
                .map(CheckResult::check).toList();
    }
}
