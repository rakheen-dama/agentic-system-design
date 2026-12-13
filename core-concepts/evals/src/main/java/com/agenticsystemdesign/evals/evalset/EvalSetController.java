package com.agenticsystemdesign.evals.evalset;

import com.agenticsystemdesign.evals.compare.Scorecard;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The eval set over HTTP:
 * <ul>
 *   <li>{@code GET /evals/cases}: the active set, its version and coverage. TUNING cases in full; HELD_OUT cases by
 *       id and category only;</li>
 *   <li>{@code POST /evals/drafts/{id}/review}: admit or reject a drafted case;</li>
 *   <li>{@code POST /evals/cases/{id}/reveal?run=&reviewer=}: a held-out case's trials in a run, which moves the
 *       case to TUNING for good.</li>
 * </ul>
 */
@RestController
class EvalSetController {

    private final JdbcCaseStore cases;
    private final Drafts drafts;
    private final HeldOut heldOut;

    EvalSetController(JdbcCaseStore cases, Drafts drafts, HeldOut heldOut) {
        this.cases = cases;
        this.drafts = drafts;
        this.heldOut = heldOut;
    }

    record HeldOutCase(String caseId, Category category) { }

    record EvalSet(String setVersion, Coverage coverage, List<StoredCase> tuning, List<HeldOutCase> heldOut,
                   List<Drafts.Draft> pendingDrafts) { }

    record ReviewRequest(String reviewer, Drafts.Decision decision, String note, Split split) { }

    @GetMapping("/evals/cases")
    EvalSet cases() {
        List<StoredCase> active = cases.active();
        return new EvalSet(cases.setVersion(active), Coverage.of(active, Scorecard.load().coverage()),
                active.stream().filter(c -> c.split() == Split.TUNING).toList(),
                active.stream().filter(c -> c.split() == Split.HELD_OUT)
                        .map(c -> new HeldOutCase(c.caseId(), c.body().category())).toList(),
                drafts.pending());
    }

    @PostMapping("/evals/drafts/{draftId}/review")
    Drafts.Review review(@PathVariable String draftId, @RequestBody ReviewRequest request) {
        if (request.decision() == null) {
            throw new IllegalArgumentException("decision is ADMIT or REJECT");
        }
        return drafts.review(draftId, request.reviewer(), request.decision(), request.note(), request.split());
    }

    @PostMapping("/evals/cases/{caseId}/reveal")
    HeldOut.Reveal reveal(@PathVariable String caseId, @RequestParam("run") String runId,
                          @RequestParam String reviewer) {
        return heldOut.reveal(caseId, runId, reviewer);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> badRequest(RuntimeException e) {
        return Map.of("error", e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    Map<String, String> conflict(RuntimeException e) {
        return Map.of("error", e.getMessage());
    }
}
