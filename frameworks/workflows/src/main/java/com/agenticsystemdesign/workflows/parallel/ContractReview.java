package com.agenticsystemdesign.workflows.parallel;

import com.agenticsystemdesign.workflows.parallel.SectionResult.Finding;
import com.agenticsystemdesign.workflows.parallel.SectionResult.Missing;
import com.agenticsystemdesign.workflows.parallel.SectionResult.Read;
import java.util.ArrayList;
import java.util.List;

/** What the review may say. "Review complete" exists only when no section is missing. */
public record ContractReview(String summary, List<Finding> findings, List<String> notReviewed) {

    static ContractReview of(List<Section> sections, List<? extends SectionResult> results) {
        List<Finding> findings = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (int i = 0; i < sections.size(); i++) { // the results come in the order of the sections
            switch (results.get(i)) {
                case Read read -> findings.addAll(read.findings());
                case Missing gap -> missing.add(sections.get(i).heading() + ": " + gap.why());
            }
        }
        return new ContractReview(summary(sections.size(), findings.size(), missing), findings, missing);
    }

    private static String summary(int sections, int found, List<String> missing) {
        return missing.isEmpty() ? "Review complete. Problems found: " + found
                : "INCOMPLETE: %d of %d sections reviewed. Not reviewed: %s. Problems found in the others: %d"
                        .formatted(sections - missing.size(), sections, String.join("; ", missing), found);
    }
}
