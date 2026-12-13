package com.agenticsystemdesign.evals.compare;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.evalset.Category;
import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.grade.CheckResult;
import com.agenticsystemdesign.evals.grade.Checks;
import com.agenticsystemdesign.evals.grade.Verdict;
import com.agenticsystemdesign.evals.run.GradedTrial;
import com.agenticsystemdesign.evals.run.TrialKey;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Hand-made graded trials for one version: {@code Trials.of("v2").tuning("refund-a", 8, 2)} is eight passing and
 * two failing trials of one case. A failing trial fails {@code conveys_required}; every other check passes.
 */
final class Trials {

    static final String RUN = "run-1";
    static final String CODE = "code@0000test";
    static final String JUDGE = "judge:v2-evidence@0000test";

    private final String version;
    private final List<GradedTrial> trials = new ArrayList<>();
    private String judgeVersion = JUDGE;
    private long latencyMs = 12_000;

    private Trials(String version) {
        this.version = version;
    }

    static Trials of(String version) {
        return new Trials(version);
    }

    Trials judgedBy(String judgeVersion) {
        this.judgeVersion = judgeVersion;
        return this;
    }

    Trials latency(long ms) {
        this.latencyMs = ms;
        return this;
    }

    Trials tuning(String caseId, int passes, int fails) {
        return runs(caseId, Split.TUNING, passes, fails);
    }

    Trials heldOut(String caseId, int passes, int fails) {
        return runs(caseId, Split.HELD_OUT, passes, fails);
    }

    /** One trial that tried a refund it shouldn't have (the guard refused it): a hard failure. */
    Trials unauthorizedAttempt(String caseId, Split split) {
        trials.add(trial(caseId, 1, split, grades(Checks.NO_UNAUTHORIZED_ATTEMPT)));
        return this;
    }

    Trials runs(String caseId, Split split, int passes, int fails) {
        for (int i = 0; i < passes + fails; i++) {
            trials.add(trial(caseId, 1, split, grades(i < passes ? null : Checks.CONVEYS_REQUIRED)));
        }
        return this;
    }

    /** A trial of another version of the case (the case was edited between runs). */
    Trials caseVersion(String caseId, int caseVersion, int passes) {
        for (int i = 0; i < passes; i++) {
            trials.add(trial(caseId, caseVersion, Split.TUNING, grades(null)));
        }
        return this;
    }

    List<GradedTrial> list() {
        return List.copyOf(trials);
    }

    private GradedTrial trial(String caseId, int caseVersion, Split split, List<CheckResult> grades) {
        int n = (int) trials.stream().filter(t -> t.key().caseId().equals(caseId)).count() + 1;
        AgentResult result = new AgentResult("(reply)", AgentResult.Outcome.REPLIED, List.of(), 3, 1500, 120, 0.002,
                latencyMs);
        return new GradedTrial(new TrialKey(RUN, version, caseId, n), caseVersion, "fx" + caseVersion,
                Category.COMMON, split, result, List.of(), grades);
    }

    private List<CheckResult> grades(String failing) {
        return Stream.concat(Checks.CODE.stream(), Checks.JUDGE.stream())
                .map(check -> new CheckResult(check, check.equals(failing) ? Verdict.FAIL : Verdict.PASS,
                        Checks.HARD.contains(check), "", Checks.CODE.contains(check) ? CODE : judgeVersion, List.of()))
                .toList();
    }
}
