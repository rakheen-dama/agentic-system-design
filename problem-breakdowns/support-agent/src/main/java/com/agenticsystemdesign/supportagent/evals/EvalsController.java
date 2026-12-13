package com.agenticsystemdesign.supportagent.evals;

import com.agenticsystemdesign.supportagent.evals.Drafts.Correction;
import com.agenticsystemdesign.supportagent.evals.Drafts.Draft;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The suite over HTTP: a rep files a correction on a case (a draft scenario), an expert approves or rejects drafts,
 * and a rep or expert starts a suite run (it runs in the background; results also land in build/evals/).
 */
@RestController
class EvalsController {

    /** A run costs model time and money (capped by agent.evals.budget-usd too): a small bound on repeats. */
    private static final int MAX_TRIALS = 5;

    private final Drafts drafts;
    private final SuiteRunner suite;
    private final AtomicReference<String> running = new AtomicReference<>();
    private final Map<String, SuiteRunner.Result> results = new ConcurrentHashMap<>();

    EvalsController(Drafts drafts, SuiteRunner suite) {
        this.drafts = drafts;
        this.suite = suite;
    }

    @PostMapping("/rep/cases/{caseId}/corrections")
    ResponseEntity<Draft> correct(@PathVariable String caseId, @RequestBody Correction correction,
                                  Authentication who) {
        return ResponseEntity.status(HttpStatus.CREATED).body(drafts.draft(caseId, who.getName(), correction));
    }

    @GetMapping("/evals/drafts")
    List<Draft> drafts() {
        return drafts.list();
    }

    @PostMapping("/evals/drafts/{draftId}/approve")
    Draft approve(@PathVariable String draftId, Authentication who) {
        return drafts.decide(draftId, expert(who), true);
    }

    @PostMapping("/evals/drafts/{draftId}/reject")
    Draft reject(@PathVariable String draftId, Authentication who) {
        return drafts.decide(draftId, expert(who), false);
    }

    /** Starts a run in the background; one at a time (the laptop has one model). */
    @PostMapping("/evals/runs")
    ResponseEntity<Map<String, Object>> run(@RequestBody(required = false) Map<String, Integer> body) {
        int trials = body == null ? 1 : body.getOrDefault("trials", 1);
        if (trials < 1 || trials > MAX_TRIALS) {
            return ResponseEntity.badRequest().body(Map.of("error", "trials must be 1 to " + MAX_TRIALS));
        }
        String ticket = "pending-" + System.currentTimeMillis();
        if (!running.compareAndSet(null, ticket)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "a suite run is in progress"));
        }
        Thread.ofVirtual().name("suite-run").start(() -> {
            try {
                SuiteRunner.Result r = suite.run(trials);
                results.put(r.runId(), r);
                results.put("latest", r);
            } finally {
                running.set(null);
            }
        });
        return ResponseEntity.accepted().body(Map.of("status", "started", "trials", trials));
    }

    @GetMapping("/evals/runs/latest")
    ResponseEntity<?> latest() {
        SuiteRunner.Result r = results.get("latest");
        if (r == null) {
            return ResponseEntity.ok(Map.of("status", running.get() == null ? "none" : "running"));
        }
        return ResponseEntity.ok(Map.of("status", running.get() == null ? "done" : "running", "run_id", r.runId(),
                "model", r.model(), "reports", r.reports(), "failures", r.failures(), "skipped", r.skipped(),
                "cost_usd", r.costUsd(), "output", r.output().toString()));
    }

    /** Only a support expert's approval puts a draft in the suite. */
    private static String expert(Authentication who) {
        boolean expert = who.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_EXPERT"::equals);
        if (!expert) {
            throw new org.springframework.security.access.AccessDeniedException("only a support expert decides drafts");
        }
        return who.getName();
    }
}
