package com.agenticsystemdesign.reflection.write;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.brief.Fact;
import com.agenticsystemdesign.reflection.check.CodeChecks;
import com.agenticsystemdesign.reflection.check.CodeFailure;
import com.agenticsystemdesign.reflection.check.Texts;
import com.agenticsystemdesign.reflection.critic.Finding;
import com.agenticsystemdesign.reflection.version.Version;
import com.agenticsystemdesign.reflection.version.VersionHistory;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * All the reviser gets: the facts, the best version, and instructions that code wrote from fixed sentences. The
 * critic's reasons and the request have no way in. The only words a model wrote are quotes from this run's own
 * versions.
 */
public record RevisionOrder(List<Fact> facts, String text, List<String> instructions) {

    public static RevisionOrder of(Brief brief, VersionHistory history) {
        Version best = history.best();
        Stream<String> failures = best.failures().stream().map(f -> instruction(brief, f, best.text()));
        Stream<String> findings = history.findingsIn(best).stream()
                .map(f -> "Rule: %s The notice says: \"%s\" The fact is %s: \"%s\" Correct it.".formatted(
                        f.criterion().rule(), f.quote(), f.factId(), brief.fact(f.factId()).text()));
        Stream<String> rejected = history.rejected().flatMap(v -> whyRejected(brief, history, v)).stream();
        return new RevisionOrder(brief.facts(), best.text(),
                Stream.of(failures, findings, rejected).flatMap(lines -> lines).distinct().toList());
    }

    private static String instruction(Brief brief, CodeFailure failure, String text) {
        String fact = failure.factId() == null ? "" : brief.fact(failure.factId()).text();
        return switch (failure.kind()) {
            case MISSING_DETAIL -> "Missing: \"%s\", from %s: \"%s\" Add it exactly as written."
                    .formatted(failure.detail(), failure.factId(), fact);
            case UNSUPPORTED_NUMBER -> "The number %s is in no CONFIRMED or COMMITMENT fact. Remove it."
                    .formatted(failure.detail());
            case TOO_LONG -> "The notice has %d words. Shorten it to at most %d words."
                    .formatted(Texts.countWords(text), CodeChecks.MAX_WORDS);
            case UNCONFIRMED_AS_KNOWN -> ("The notice says \"%s\" as if it were known. %s is UNCONFIRMED: \"%s\" "
                    + "Leave it out, or say that it is not confirmed.")
                    .formatted(failure.detail(), failure.factId(), fact);
        };
    }

    /**
     * What the rejected revision broke, so that the next try from the same version knows. Empty when it broke nothing
     * and mended nothing: then the next try is the same request again, and only the temperature makes it differ.
     */
    private static Optional<String> whyRejected(Brief brief, VersionHistory history, Version rejected) {
        Version best = history.best();
        String added = rejected.failures().stream().filter(f -> !best.failures().contains(f))
                .map(f -> instruction(brief, f, rejected.text())).collect(Collectors.joining("; "));
        if (!added.isEmpty()) {
            return Optional.of("An earlier revision was rejected because of this: " + added);
        }
        List<Finding> findings = history.findingsIn(rejected);
        if (findings.isEmpty()) {
            return Optional.empty();
        }
        Finding last = findings.getLast();
        return Optional.of("An earlier revision was rejected because it %s \"%s\". Rule: %s".formatted(
                last.appliesTo(best.text()) ? "still said" : "said", last.quote(), last.criterion().rule()));
    }
}
