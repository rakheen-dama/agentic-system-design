package com.agenticsystemdesign.codereviewbot.evals;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class EvalController {

    record Start(String split, List<String> versions, Integer trials, BigDecimal capUsd) { }

    record Judgment(String reviewId, int finding, boolean realBug, String by, String note) { }

    private final EvalRuns runs;

    EvalController(EvalRuns runs) {
        this.runs = runs;
    }

    @PostMapping(path = "/evals/runs", consumes = "application/json")
    Map<String, String> start(@RequestBody Start s) {
        return Map.of("run_id", runs.start(s.split(), s.versions(), s.trials() == null ? 1 : s.trials(),
                s.capUsd() == null ? BigDecimal.ONE : s.capUsd()));
    }

    @GetMapping("/evals/runs/{id}")
    Map<String, Object> report(@PathVariable String id) {
        EvalRuns.Report r = runs.report(id);
        return Map.of("run", id, "status", r.status(), "stopped", String.valueOf(r.stopped()), "split", r.split(),
                "versions", r.versions().stream().map(EvalController::readable).toList(), "needs_a_person",
                r.needsAPerson());
    }

    @PostMapping(path = "/evals/judgments", consumes = "application/json")
    void judge(@RequestBody Judgment j) {
        runs.judge(j.reviewId(), j.finding(), j.realBug(), j.by(), j.note());
    }

    private static Map<String, Object> readable(EvalRuns.VersionReport v) {
        return Map.of("version", v.version(), "trials", v.trials(), "incomplete", v.incomplete(),
                "reviewer_alone", readable(v.reviewerAlone()), "after_verification", readable(v.afterVerification()),
                "cost_usd", "mean %.4f, total %.4f".formatted(v.meanCostUsd(), v.totalCostUsd()),
                "seconds", "mean %.0f, max %.0f".formatted(v.meanSeconds(), v.maxSeconds()));
    }

    private static Map<String, String> readable(EvalRuns.Score s) {
        return Map.of("recall", s.recall().toString(), "precision", s.precision().toString(),
                "precision_if_unjudged_are_right", s.bestPrecision().toString(),
                "quiet_when_clean", s.quietWhenClean().toString());
    }
}
