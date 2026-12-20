package com.agenticsystemdesign.parallelization.web;

import com.agenticsystemdesign.parallelization.demo.FaultInjectingModel.Fault;
import com.agenticsystemdesign.parallelization.fanout.BranchResult;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.Done;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.Failed;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.TimedOut;
import com.agenticsystemdesign.parallelization.fanout.Coverage;
import com.agenticsystemdesign.parallelization.fanout.Limits;
import com.agenticsystemdesign.parallelization.report.TimingReport;
import com.agenticsystemdesign.parallelization.review.Contract;
import com.agenticsystemdesign.parallelization.review.Finding;
import com.agenticsystemdesign.parallelization.review.NaiveReview;
import com.agenticsystemdesign.parallelization.review.ReviewAnswer.MissingSection;
import com.agenticsystemdesign.parallelization.review.ReviewService;
import com.agenticsystemdesign.parallelization.run.Run;
import com.agenticsystemdesign.parallelization.web.RequestSetup.Setup;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The contract's review, with the pattern and without it. */
@RestController
@RequestMapping("/reviews")
class ReviewController {

    private static final int MAX_SLOTS = 8;

    /** Every field is optional. {@code budgetUsd} can only lower the configured cap. */
    record ReviewRequest(Map<String, Fault> faults, Integer slots, Double budgetUsd) { }

    record BranchView(String id, String outcome, long elapsedMs) { }

    record Cost(double spentUsd, double inFlightUsd, double capUsd) {
        static Cost of(Run run) {
            Run.Totals totals = run.totals();
            return new Cost(totals.costUsd(), totals.inFlightUsd(), totals.budgetUsd());
        }
    }

    record ReviewView(String runId, Coverage.Level status, String text, List<Finding> findings,
                      List<MissingSection> gaps, List<BranchView> branches, TimingReport timing, Cost cost) { }

    record NaiveView(String runId, String text, List<Finding> findings) { }

    private final RequestSetup setup;
    private final Contract contract;
    private final Limits limits;
    private final ReviewService reviews;
    private final NaiveReview naive;

    ReviewController(RequestSetup setup, Contract contract, Limits limits, ReviewService reviews, NaiveReview naive) {
        this.setup = setup;
        this.contract = contract;
        this.limits = limits;
        this.reviews = reviews;
        this.naive = naive;
    }

    @PostMapping
    ReviewView review(@RequestBody(required = false) ReviewRequest body) {
        ReviewRequest request = orDefaults(body);
        if (request.slots() != null && (request.slots() < 1 || request.slots() > MAX_SLOTS)) {
            throw RequestSetup.badRequest("slots must be from 1 to " + MAX_SLOTS + ", not " + request.slots());
        }
        Setup call = setup.start(request.budgetUsd(), request.faults(), contract.sectionIds());
        ReviewService.Review review = reviews.review(call.gateway(), call.run(),
                request.slots() == null ? limits : limits.withSlots(request.slots()));
        return new ReviewView(call.run().id(), review.answer().status(), review.answer().text(),
                review.answer().findings(), review.answer().gaps(),
                review.branches().stream().map(ReviewController::view).toList(), review.timing(),
                Cost.of(call.run()));
    }

    /** {@code slots} is ignored: this version has none. */
    @PostMapping("/naive")
    NaiveView naive(@RequestBody(required = false) ReviewRequest body) {
        ReviewRequest request = orDefaults(body);
        Setup call = setup.start(request.budgetUsd(), request.faults(), contract.sectionIds());
        NaiveReview.NaiveAnswer answer = naive.review(call.gateway(), call.run());
        return new NaiveView(call.run().id(), answer.text(), answer.findings());
    }

    private static ReviewRequest orDefaults(ReviewRequest body) {
        return body != null ? body : new ReviewRequest(null, null, null);
    }

    private static BranchView view(BranchResult<?> result) {
        String outcome = switch (result) {
            case Done<?> _ -> "DONE";
            case Failed<?> failed -> failed.failure().kind().name();
            case TimedOut<?> late -> late.started() ? "TIMED_OUT" : "NOT_STARTED";
        };
        return new BranchView(result.id(), outcome, result.elapsed().toMillis());
    }
}
