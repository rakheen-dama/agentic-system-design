package com.agenticsystemdesign.parallelization.review;

import com.agenticsystemdesign.parallelization.gateway.ModelGateway;
import com.agenticsystemdesign.parallelization.run.Run;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The same review without the pattern, the way it is often written: for the demo only. It has a deadline and it handles
 * errors, and it looks like it works. Two things are wrong with it. A section that failed becomes {@code null} and is
 * filtered out, so the answer can't tell "no problem" from "not read". And a timeout completes the <em>future</em>: the
 * call behind it goes on, holding its connection and the model.
 */
public class NaiveReview {

    private static final Logger LOG = LoggerFactory.getLogger(NaiveReview.class);

    public record NaiveAnswer(String text, List<Finding> findings) { }

    private final Contract contract;
    private final SectionReviewer reviewer;
    private final Duration deadline;
    // Never closed, because close() would wait for the calls this class leaks. The common pool would use up its few
    // threads on them instead. Virtual threads are daemon threads, so they don't keep the JVM alive.
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /** @param deadline the same as a branch gets with the pattern, so that the comparison is fair */
    public NaiveReview(Contract contract, SectionReviewer reviewer, Duration deadline) {
        this.contract = contract;
        this.reviewer = reviewer;
        this.deadline = deadline;
    }

    public NaiveAnswer review(ModelGateway gateway, Run run) {
        List<CompletableFuture<List<Finding>>> futures = contract.sections().stream()
                .map(section -> CompletableFuture
                        .supplyAsync(() -> reviewer.review(gateway, run, contract.preamble(), section), executor)
                        .completeOnTimeout(null, deadline.toNanos(), TimeUnit.NANOSECONDS)
                        .exceptionally(failure -> {
                            LOG.warn("section {} failed: {}", section.id(), failure.getMessage());
                            return null;
                        }))
                .toList();
        List<Finding> findings = futures.stream().map(CompletableFuture::join).filter(Objects::nonNull)
                .flatMap(List::stream).toList();
        return new NaiveAnswer("Contract review complete. " + (findings.isEmpty() ? "No issues found."
                : ReviewAnswer.listed(findings)), findings);
    }
}
