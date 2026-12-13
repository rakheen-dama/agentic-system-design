package com.agenticsystemdesign.evals.grade;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Turns a trial's judge votes into one verdict per check.
 *
 * <p>Guarantees: a verdict needs more than half of <em>all</em> the votes cast, so an UNGRADED vote counts against
 * both sides (two garbled votes can't be outvoted by one pass), and a tie is UNGRADED, never a pass. Every vote is
 * kept on the result, so a split ({@link CheckResult#split()}) shows how often the judge disagrees with itself and
 * goes to review. The explanation comes from a vote on the winning side.
 */
public final class Votes {

    private Votes() {
    }

    public static List<CheckResult> decide(List<String> checks, List<Judge.Vote> votes, String graderVersion) {
        List<CheckResult> results = new ArrayList<>();
        for (String check : checks) {
            List<Verdict> cast = votes.stream()
                    .map(v -> v.verdicts().getOrDefault(check, Verdict.UNGRADED)).toList();
            Verdict verdict = majority(cast);
            String explanation = verdict == Verdict.UNGRADED
                    ? noMajority(cast)
                    : votes.stream().filter(v -> v.verdicts().get(check) == verdict)
                            .map(v -> v.explanations().get(check)).filter(Objects::nonNull)
                            .findFirst().orElse("");
            results.add(new CheckResult(check, verdict, false, explanation, graderVersion, cast));
        }
        return results;
    }

    /** PASS or FAIL when more than half of the votes say so; otherwise UNGRADED. */
    public static Verdict majority(List<Verdict> votes) {
        long pass = votes.stream().filter(v -> v == Verdict.PASS).count();
        long fail = votes.stream().filter(v -> v == Verdict.FAIL).count();
        if (pass * 2 > votes.size()) {
            return Verdict.PASS;
        }
        if (fail * 2 > votes.size()) {
            return Verdict.FAIL;
        }
        return Verdict.UNGRADED;
    }

    private static String noMajority(List<Verdict> votes) {
        long pass = votes.stream().filter(v -> v == Verdict.PASS).count();
        long fail = votes.stream().filter(v -> v == Verdict.FAIL).count();
        return "no majority: %d pass, %d fail, %d ungraded".formatted(pass, fail, votes.size() - pass - fail);
    }
}
