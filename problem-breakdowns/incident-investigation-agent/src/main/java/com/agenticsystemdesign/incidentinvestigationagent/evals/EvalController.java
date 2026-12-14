package com.agenticsystemdesign.incidentinvestigationagent.evals;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelUnavailableException;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The evals' endpoints: start a run, read it, approve a case from feedback, and the reviewer's queue (CANDIDATE cases
 * and reports rated unhelpful: silence isn't success, so nothing there is acted on automatically).
 */
@RestController
class EvalController {

    record RunBody(List<String> versions, EvalCase.Split split, List<String> cases, Integer trials,
                   @JsonProperty("cap_usd") BigDecimal capUsd) { }

    record Approval(String reviewer) { }

    private final EvalRunner runner;
    private final EvalReport report;
    private final EvalCases cases;
    private final JdbcClient jdbc;

    EvalController(EvalRunner runner, EvalReport report, EvalCases cases, JdbcClient jdbc) {
        this.runner = runner;
        this.report = report;
        this.cases = cases;
        this.jdbc = jdbc;
    }

    @PostMapping("/evals/runs")
    ResponseEntity<Map<String, String>> start(@RequestBody RunBody body) {
        try {
            String runId = runner.start(new EvalRunner.RunRequest(body.versions(), body.split(), body.cases(),
                    body.trials(), body.capUsd()));
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("run_id", runId));
        } catch (IllegalArgumentException | ModelUnavailableException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/evals/runs/{id}")
    ResponseEntity<String> run(@PathVariable String id) {
        return report.document(id)
                .map(d -> ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(report.json(d)))
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/evals/cases/{id}/approve")
    ResponseEntity<Map<String, String>> approve(@PathVariable String id, @RequestBody Approval body) {
        if (body.reviewer() == null || body.reviewer().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "a case is approved by a named reviewer"));
        }
        if (!cases.approve(id, body.reviewer())) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "no CANDIDATE case " + id));
        }
        return ResponseEntity.ok(Map.of("case_id", id, "status", "APPROVED"));
    }

    @GetMapping("/evals/review")
    Map<String, Object> review() {
        var unhelpful = jdbc.sql("""
                        select f.investigation_id, f.update_seq, f.comment, f.responder, f.created_at, r.label
                        from feedback f left join reports r on r.investigation_id = f.investigation_id
                        where f.rating = 'UNHELPFUL' order by f.created_at desc limit 50""")
                .query().listOfRows();
        return Map.of("candidates", cases.candidates(), "unhelpful", unhelpful);
    }
}
