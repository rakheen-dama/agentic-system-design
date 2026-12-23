package com.agenticsystemdesign.codereviewbot.evals;

import com.agenticsystemdesign.codereviewbot.evals.BenchmarkCase.Claim;
import com.agenticsystemdesign.codereviewbot.findings.Finding;

/**
 * Grades one finding against what is known. The answers list the bugs we know of, not every bug there is, so a finding
 * they don't mention is neither right nor wrong yet: a person has to look at it. The same goes for one that is only in
 * the right place. Code can recognise a bug by the other file it breaks; a finding that cites nothing but the changed
 * file could be about anything in it.
 */
final class Grader {

    enum Grade { REAL, FALSE_ALARM, NEEDS_A_PERSON }

    private Grader() { }

    /** @param judged a person's word on this finding, or null */
    static Grade grade(BenchmarkCase answer, Finding finding, Boolean judged) {
        if (judged != null) {
            return judged ? Grade.REAL : Grade.FALSE_ALARM;
        }
        if (identifies(answer.bug(), finding)) {
            return Grade.REAL;
        }
        return identifies(answer.falseAlarm(), finding) ? Grade.FALSE_ALARM : Grade.NEEDS_A_PERSON;
    }

    static boolean finds(BenchmarkCase answer, Finding finding, Boolean judged) {
        return inPlace(answer.bug(), finding) && (judged == null ? identifies(answer.bug(), finding) : judged);
    }

    private static boolean identifies(Claim claim, Finding finding) {
        return inPlace(claim, finding) && finding.evidence().stream()
                .anyMatch(e -> !e.path().equals(claim.path()) && claim.showsIn().contains(e.path()));
    }

    private static boolean inPlace(Claim claim, Finding finding) {
        return claim != null && claim.path().equals(finding.path())
                && finding.evidence().stream().anyMatch(e -> claim.showsIn().contains(e.path()));
    }
}
