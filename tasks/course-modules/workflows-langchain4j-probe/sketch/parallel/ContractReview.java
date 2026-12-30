package com.agenticsystemdesign.workflows.parallel;

import com.agenticsystemdesign.workflows.parallel.SectionResult.Finding;
import com.agenticsystemdesign.workflows.parallel.SectionResult.Missing;
import com.agenticsystemdesign.workflows.parallel.SectionResult.Read;
import java.util.ArrayList;
import java.util.List;

/** What the review may say. "Nothing found" exists only when no section is missing. */
public record ContractReview(int sections, List<Finding> findings, List<String> notReviewed) {

    static ContractReview of(List<Section> sections, List<SectionResult> results) {
        List<Finding> findings = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (int i = 0; i < sections.size(); i++) { // the results come in the order of the sections
            switch (results.get(i)) {
                case Read read -> findings.addAll(read.findings());
                case Missing gap -> missing.add(sections.get(i).heading() + ": " + gap.why());
            }
        }
        return new ContractReview(sections.size(), findings, missing);
    }

    String text() {
        String found = findings.size() + " problem(s) found";
        return notReviewed.isEmpty() ? "Review complete. " + found
                : "INCOMPLETE: %d of %d sections reviewed. Not reviewed: %s. In the others: %s".formatted(
                        sections - notReviewed.size(), sections, String.join("; ", notReviewed), found);
    }
}
