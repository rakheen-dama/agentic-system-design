package com.agenticsystemdesign.parallelization.review;

import com.agenticsystemdesign.parallelization.fanout.Branch;
import com.agenticsystemdesign.parallelization.fanout.BranchResult;
import com.agenticsystemdesign.parallelization.fanout.FanOut;
import com.agenticsystemdesign.parallelization.fanout.Limits;
import com.agenticsystemdesign.parallelization.gateway.ModelGateway;
import com.agenticsystemdesign.parallelization.report.TimingReport;
import com.agenticsystemdesign.parallelization.run.Run;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Sectioning, whole: one branch per section, side by side, then code puts the answer together. */
public class ReviewService {

    public record Review(ReviewAnswer answer, List<BranchResult<List<Finding>>> branches, TimingReport timing) { }

    private final Contract contract;
    private final SectionReviewer reviewer;
    private final FanOut fanOut;
    private final ReviewAggregator aggregator;

    public ReviewService(Contract contract, SectionReviewer reviewer, FanOut fanOut, ReviewAggregator aggregator) {
        this.contract = contract;
        this.reviewer = reviewer;
        this.fanOut = fanOut;
        this.aggregator = aggregator;
    }

    /** @param run pays for every branch: there is one budget for the review, not one for each section */
    public Review review(ModelGateway gateway, Run run, Limits limits) {
        List<Branch<List<Finding>>> branches = contract.sections().stream()
                .map(section -> new Branch<>(section.id(),
                        () -> reviewer.review(gateway, run, contract.preamble(), section)))
                .toList();
        Instant started = Instant.now();
        long start = System.nanoTime();
        List<BranchResult<List<Finding>>> results = fanOut.run(branches, limits);
        Duration wall = Duration.ofNanos(System.nanoTime() - start);
        return new Review(aggregator.combine(contract, results), results, TimingReport.of(started, wall, run.trace()));
    }
}
