package com.agenticsystemdesign.evals.run;

import com.agenticsystemdesign.evals.Conflict;
import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.evalset.JdbcCaseStore;
import com.agenticsystemdesign.evals.evalset.Split;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Eval runs over HTTP: start one (202), resume a paused one (202), read its progress, read its trials. Trials of a
 * HELD_OUT case are 403: its details are read only through the reveal endpoint, which spends it.
 */
@RestController
class RunController {

    private final EvalRunner runner;
    private final Runs runs;
    private final JdbcCaseStore cases;

    RunController(EvalRunner runner, Runs runs, JdbcCaseStore cases) {
        this.runner = runner;
        this.runs = runs;
        this.cases = cases;
    }

    /** A run without its frozen prompts' text: the version ids hash them. */
    record RunView(String runId, String name, EvalRun.Status status, String incompleteReason, String pausedReason,
                   String evalSetVersion, List<String> versions, int cases, int trials, String judge,
                   double budgetUsd, double spentUsd, Runs.Progress progress) {

        static RunView of(EvalRun run, Runs.Progress progress) {
            return new RunView(run.runId(), run.name(), run.status(), run.incompleteReason(), run.pausedReason(),
                    run.evalSetVersion(),
                    run.versions().stream().map(SystemVersion::id).toList(), run.cases().size(), run.trials(),
                    run.judge() == null ? null : run.judge().id(), run.budgetUsd(), run.spentUsd(), progress);
        }
    }

    /** @param trialsHidden trials of cases that are HELD_OUT now, left out of this list */
    record Trials(String runId, List<GradedTrial> trials, int trialsHidden) { }

    @PostMapping("/evals/runs")
    ResponseEntity<RunView> start(@RequestBody RunSpec spec) {
        EvalRun run = runner.start(spec);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(RunView.of(run, runs.progress(run)));
    }

    /** Carries on a run a model outage paused (or a crash cut off): only its missing trials and votes run. */
    @PostMapping("/evals/runs/{runId}/resume")
    ResponseEntity<RunView> resume(@PathVariable String runId) {
        EvalRun run = load(runId);
        if (run.finished()) {
            throw new Conflict("run " + runId + " is " + run.status() + ": there is nothing to resume");
        }
        runner.resume(runId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(RunView.of(run, runs.progress(run)));
    }

    @GetMapping("/evals/runs/{runId}")
    RunView run(@PathVariable String runId) {
        EvalRun run = load(runId);
        return RunView.of(run, runs.progress(run));
    }

    @GetMapping("/evals/runs/{runId}/trials")
    ResponseEntity<?> trials(@PathVariable String runId, @RequestParam(required = false) String caseId) {
        load(runId);
        if (caseId != null && cases.currentSplit(caseId).orElse(Split.TUNING) == Split.HELD_OUT) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "error", caseId + " is held out: its trials are reported in aggregate only",
                    "hint", "POST /evals/cases/" + caseId + "/reveal?run=" + runId + "&reviewer=<you> returns them"
                            + " and moves the case to TUNING for good"));
        }
        List<GradedTrial> all = runs.graded(runId).stream()
                .filter(t -> caseId == null || t.key().caseId().equals(caseId)).toList();
        Map<String, Split> splits = new HashMap<>();
        List<GradedTrial> visible = all.stream().filter(t -> splits.computeIfAbsent(t.key().caseId(),
                id -> cases.currentSplit(id).orElse(Split.TUNING)) == Split.TUNING).toList();
        return ResponseEntity.ok(new Trials(runId, visible, all.size() - visible.size()));
    }

    private EvalRun load(String runId) {
        return runs.load(runId).orElseThrow(() -> new NoSuchElementException("no run " + runId));
    }
}
