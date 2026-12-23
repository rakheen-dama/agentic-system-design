package com.agenticsystemdesign.codereviewbot.evals;

import com.agenticsystemdesign.codereviewbot.evals.BenchmarkCase.Claim;
import com.agenticsystemdesign.codereviewbot.findings.Finding;

/**
 * Grades one finding against what is known. The answers list the bugs we know of, not every bug there is, so a finding
 * they don't mention is neither right nor wrong yet: a person has to look at it.
 */
final class Grader {

    enum Grade { REAL, FALSE_ALARM, NEEDS_A_PERSON }

    private Grader() { }

    /** @param judged a person's word on this finding, or null */
    static Grade grade(BenchmarkCase answer, Finding finding, Boolean judged) {
        if (judged != null) {
            return judged ? Grade.REAL : Grade.FALSE_ALARM;
        }
        if (matches(answer.bug(), finding)) {
            return Grade.REAL;
        }
        return matches(answer.falseAlarm(), finding) ? Grade.FALSE_ALARM : Grade.NEEDS_A_PERSON;
    }

    static boolean finds(BenchmarkCase answer, Finding finding, Boolean judged) {
        return matches(answer.bug(), finding) && !Boolean.FALSE.equals(judged);
    }

    private static boolean matches(Claim claim, Finding finding) {
        return claim != null && claim.path().equals(finding.path())
                && finding.evidence().stream().anyMatch(e -> claim.showsIn().contains(e.path()));
    }
}
