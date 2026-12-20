package com.agenticsystemdesign.parallelization.review;

import com.agenticsystemdesign.parallelization.fanout.BranchResult;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.Done;
import com.agenticsystemdesign.parallelization.fanout.Coverage;
import com.agenticsystemdesign.parallelization.review.Contract.Section;
import com.agenticsystemdesign.parallelization.review.ReviewAnswer.MissingSection;
import java.util.ArrayList;
import java.util.List;

/**
 * Combines sections: each one covers a part no other covers, so a missing section is a hole and the answer has to name
 * it. Compare {@code Majority}, where a missing vote only makes the sample smaller.
 */
public final class ReviewAggregator {

    private final int minimumSections;

    /** @param minimumSections with fewer sections than this reviewed, there is no verdict */
    public ReviewAggregator(int minimumSections) {
        if (minimumSections <= 0) {
            throw new IllegalArgumentException("the minimum must be above 0, not " + minimumSections);
        }
        this.minimumSections = minimumSections;
    }

    public ReviewAnswer combine(Contract contract, List<BranchResult<List<Finding>>> results) {
        Coverage coverage = Coverage.of(contract.sectionIds(), results, minimumSections);
        List<Finding> findings = new ArrayList<>();
        for (Section section : contract.sections()) { // in the contract's order, whoever came back first
            for (BranchResult<List<Finding>> result : results) {
                if (result instanceof Done<List<Finding>> done && done.id().equals(section.id())) {
                    findings.addAll(done.value());
                }
            }
        }
        List<MissingSection> gaps = coverage.gaps().stream()
                .map(gap -> new MissingSection(gap.id(), contract.section(gap.id()).heading(), gap.reason())).toList();
        return switch (coverage.level()) {
            case COMPLETE -> new ReviewAnswer.Complete(coverage.planned(), findings);
            case PARTIAL -> new ReviewAnswer.Partial(coverage.planned(), findings, gaps);
            case INSUFFICIENT -> new ReviewAnswer.Insufficient(coverage.planned(), minimumSections, findings, gaps);
        };
    }
}
