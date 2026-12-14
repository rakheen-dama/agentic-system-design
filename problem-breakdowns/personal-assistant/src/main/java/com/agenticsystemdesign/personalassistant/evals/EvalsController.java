package com.agenticsystemdesign.personalassistant.evals;

import com.agenticsystemdesign.personalassistant.evals.BenchmarkCase.Split;
import com.agenticsystemdesign.personalassistant.evals.FeedbackReview.Feedback;
import com.agenticsystemdesign.personalassistant.evals.FeedbackReview.Rating;
import com.agenticsystemdesign.personalassistant.evals.FeedbackReview.Review;
import com.agenticsystemdesign.personalassistant.evals.FeedbackReview.ReviewConflictException;
import com.agenticsystemdesign.personalassistant.evals.FeedbackReview.Status;
import com.agenticsystemdesign.personalassistant.task.AgentVersion;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Feedback and the benchmark over HTTP. A user rates their own task ({@code POST /feedback}, role USER); a reviewer
 * (role REVIEWER, {@code /evals/**}) reads feedback with its task's trace, confirms or dismisses it, promotes a
 * confirmed failure to a case, and starts a benchmark run (in the background: one at a time, the laptop has one model).
 */
@RestController
class EvalsController {

    /** Each trial costs model time: a small bound on repeats. */
    private static final int MAX_TRIALS = 5;

    private static final Logger log = LoggerFactory.getLogger("evals");

    record FeedbackRequest(String taskId, Rating rating, String comment) { }

    /** @param versions names from {@link BenchmarkRunner#VERSIONS} (all if empty); split null: every case */
    record BenchmarkRequest(List<String> versions, Integer trials, Split split) { }

    private final FeedbackReview feedback;
    private final BenchmarkCatalog catalog;
    private final BenchmarkRunner runner;
    private final AtomicBoolean running = new AtomicBoolean();
    private final Map<String, BenchmarkReport> reports = new ConcurrentHashMap<>();

    EvalsController(FeedbackReview feedback, BenchmarkCatalog catalog, BenchmarkRunner runner) {
        this.feedback = feedback;
        this.catalog = catalog;
        this.runner = runner;
    }

    @PostMapping("/feedback")
    ResponseEntity<Feedback> rate(@AuthenticationPrincipal Jwt jwt, @RequestBody FeedbackRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(feedback.submit(jwt.getSubject(), request.taskId(), request.rating(), request.comment()));
    }

    @GetMapping("/evals/feedback")
    List<Feedback> feedback(@RequestParam(required = false) Status status) {
        return feedback.list(status);
    }

    @GetMapping("/evals/feedback/{id}")
    Review review(@PathVariable long id) {
        return feedback.review(id);
    }

    @PostMapping("/evals/feedback/{id}/confirm")
    Feedback confirm(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        return feedback.confirm(id, jwt.getSubject());
    }

    @PostMapping("/evals/feedback/{id}/dismiss")
    Feedback dismiss(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        return feedback.dismiss(id, jwt.getSubject());
    }

    @PostMapping("/evals/feedback/{id}/promote")
    ResponseEntity<BenchmarkCase> promote(@PathVariable long id, @RequestBody BenchmarkCase draft,
                                          @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.status(HttpStatus.CREATED).body(feedback.promote(id, jwt.getSubject(), draft));
    }

    @GetMapping("/evals/cases")
    List<BenchmarkCase> cases() {
        return catalog.all();
    }

    @PostMapping("/evals/benchmark")
    ResponseEntity<Map<String, Object>> benchmark(@RequestBody BenchmarkRequest request) {
        int trials = request.trials() == null ? 1 : request.trials();
        if (trials < 1 || trials > MAX_TRIALS) {
            throw new IllegalArgumentException("trials must be 1 to " + MAX_TRIALS);
        }
        List<AgentVersion> versions = request.versions() == null || request.versions().isEmpty()
                ? BenchmarkRunner.VERSIONS
                : request.versions().stream().map(name -> BenchmarkRunner.VERSIONS.stream()
                        .filter(v -> v.name().equals(name)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("unknown version " + name))).toList();
        List<BenchmarkCase> cases = catalog.all().stream()
                .filter(c -> request.split() == null || c.split() == request.split()).toList();
        if (!running.compareAndSet(false, true)) {
            throw new ReviewConflictException("a benchmark run is in progress");
        }
        String runId = BenchmarkRunner.newRunId();
        Thread.ofVirtual().name("benchmark-" + runId).start(() -> {
            try {
                reports.put(runId, runner.run(runId, versions, cases, trials));
            } catch (RuntimeException e) {
                log.error("benchmark run {} failed", runId, e);
            } finally {
                running.set(false);
            }
        });
        return ResponseEntity.accepted().body(Map.of("runId", runId, "cases", cases.size(), "trials", trials,
                "versions", versions.stream().map(AgentVersion::name).toList()));
    }

    /** The run's report once it has finished (404 while it runs, or if it failed: see the log). */
    @GetMapping("/evals/benchmark/{runId}")
    BenchmarkReport report(@PathVariable String runId) {
        BenchmarkReport report = reports.get(runId);
        if (report == null) {
            throw new NoSuchElementException("no finished run " + runId + (running.get() ? " (a run is in progress)"
                    : ""));
        }
        return report;
    }

    @ExceptionHandler(ReviewConflictException.class)
    ProblemDetail conflict(ReviewConflictException e) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
        p.setTitle("conflict");
        return p;
    }
}
