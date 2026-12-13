package com.agenticsystemdesign.evals.compare;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /evals/runs/{id}/compare?baseline=&candidate=}: two versions of a run, side by side, and the gate's
 * decision. {@code baselineRun=} takes the baseline from another run (compared only on cases run at the same version
 * in the same world).
 */
@RestController
class CompareController {

    private final ComparisonService comparisons;

    CompareController(ComparisonService comparisons) {
        this.comparisons = comparisons;
    }

    @GetMapping("/evals/runs/{runId}/compare")
    ComparisonService.Report compare(@PathVariable String runId, @RequestParam String baseline,
                                     @RequestParam String candidate,
                                     @RequestParam(required = false) String baselineRun) {
        return comparisons.compare(baselineRun == null ? runId : baselineRun, baseline, runId, candidate);
    }
}
