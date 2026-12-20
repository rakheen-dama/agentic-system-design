package com.agenticsystemdesign.parallelization.review;

import com.agenticsystemdesign.parallelization.fanout.Coverage;
import java.util.List;
import java.util.stream.Collectors;

/**
 * What a review may say. Which of the three it is follows from the coverage, and only {@link Complete} has words for
 * "nothing found". Code writes the text, not a model: a model asked to merge the sections could leave the gaps out.
 */
public sealed interface ReviewAnswer {

    /** A section nobody read, and why. */
    record MissingSection(String id, String heading, String reason) { }

    Coverage.Level status();

    List<Finding> findings();

    List<MissingSection> gaps();

    String text();

    /** Every section was read. */
    record Complete(int sections, List<Finding> findings) implements ReviewAnswer {

        @Override
        public Coverage.Level status() {
            return Coverage.Level.COMPLETE;
        }

        @Override
        public List<MissingSection> gaps() {
            return List.of();
        }

        @Override
        public String text() {
            return "Contract review complete: %d of %d sections reviewed. %s".formatted(sections, sections,
                    findings.isEmpty() ? "No issues found." : listed(findings));
        }
    }

    /** Enough was read to be of use. The gaps come first, so that nobody stops reading before them. */
    record Partial(int sections, List<Finding> findings, List<MissingSection> gaps) implements ReviewAnswer {

        @Override
        public Coverage.Level status() {
            return Coverage.Level.PARTIAL;
        }

        @Override
        public String text() {
            return "INCOMPLETE: %d of %d sections reviewed. Not reviewed: %s. %s".formatted(sections - gaps.size(),
                    sections, named(gaps), soFar(findings));
        }
    }

    /** Too little was read for a verdict on the contract. What was found in it still holds, so it isn't held back. */
    record Insufficient(int sections, int minimum, List<Finding> findings, List<MissingSection> gaps)
            implements ReviewAnswer {

        @Override
        public Coverage.Level status() {
            return Coverage.Level.INSUFFICIENT;
        }

        @Override
        public String text() {
            return "NO VERDICT: only %d of %d sections reviewed, and a review needs %d. Not reviewed: %s. %s".formatted(
                    sections - gaps.size(), sections, minimum, named(gaps), soFar(findings));
        }
    }

    private static String named(List<MissingSection> gaps) {
        return gaps.stream().map(gap -> gap.heading() + " (" + gap.reason() + ")").collect(Collectors.joining(", "));
    }

    private static String soFar(List<Finding> findings) {
        return findings.isEmpty() ? "Nothing was found in what was reviewed, and nothing is known about the rest."
                : "In the reviewed sections: " + listed(findings);
    }

    static String listed(List<Finding> findings) {
        return findings.size() + (findings.size() == 1 ? " issue found: " : " issues found: ")
                + findings.stream().map(f -> "%s (%s) %s".formatted(f.clause(), f.severity(), f.problem()))
                .collect(Collectors.joining(" "));
    }
}
