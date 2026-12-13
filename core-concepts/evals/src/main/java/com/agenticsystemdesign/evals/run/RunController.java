package com.agenticsystemdesign.evals.run;

import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.evalset.JdbcCaseStore;
import com.agenticsystemdesign.evals.evalset.Split;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Eval runs over HTTP:
 * <ul>
 *   <li>{@code POST /evals/runs}: create a run and start it in the background (202);</li>
 *   <li>{@code GET /evals/runs/{id}}: its status, spend and progress; {@code POST .../resume} carries it on;</li>
 *   <li>{@code GET /evals/runs/{id}/trials?caseId=}: trials of TUNING cases. A HELD_OUT case is 403: its details
 *       are read only through the reveal endpoint, which spends it.</li>
 * </ul>
 */
@RestController
class RunController {

    private final EvalRunner runner;
    private final Runs runs;
    private final TrialStore trials;
    private final JdbcCaseStore cases;

    RunController(EvalRunner runner, Runs runs, TrialStore trials, JdbcCaseStore cases) {
        this.runner = runner;
        this.runs = runs;
        this.trials = trials;
        this.cases = cases;
    }

    /** A run without its frozen prompts' text: the version ids hash them. */
    record RunView(String runId, String name, EvalRun.Status status, String incompleteReason, String evalSetVersion,
                   List<String> versions, int cases, int trials, String judge, double budgetUsd, double spentUsd,
                   Runs.Progress progress) {

        static RunView of(EvalRun run, Runs.Progress progress) {
            return new RunView(run.runId(), run.name(), run.status(), run.incompleteReason(), run.evalSetVersion(),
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

    /** Carries on with a run that stopped on an error (one the budget ended stays INCOMPLETE). */
    @PostMapping("/evals/runs/{runId}/resume")
    ResponseEntity<RunView> resume(@PathVariable String runId) {
        EvalRun run = load(runId);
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
        List<GradedTrial> all = trials.graded(runId).stream()
                .filter(t -> caseId == null || t.key().caseId().equals(caseId)).toList();
        Map<String, Split> splits = new HashMap<>();
        List<GradedTrial> visible = all.stream().filter(t -> splits.computeIfAbsent(t.key().caseId(),
                id -> cases.currentSplit(id).orElse(Split.TUNING)) == Split.TUNING).toList();
        return ResponseEntity.ok(new Trials(runId, visible, all.size() - visible.size()));
    }

    private EvalRun load(String runId) {
        return runs.load(runId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "no run " + runId));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> badRequest(RuntimeException e) {
        return Map.of("error", e.getMessage());
    }
}
