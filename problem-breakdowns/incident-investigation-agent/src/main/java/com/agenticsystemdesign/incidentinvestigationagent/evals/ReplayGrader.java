package com.agenticsystemdesign.incidentinvestigationagent.evals;

import com.agenticsystemdesign.incidentinvestigationagent.evals.Wilson.Interval;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Grades a replay by code, never by a judge: causes are structured (kind + catalog service + change id), so
 * "did it name the right cause" is a comparison.
 * <ul>
 *   <li>A report <b>names</b> a cause when it is labelled LIKELY or SUSPECTED. UNRESOLVED and INCOMPLETE name
 *       nothing, whatever was proposed on the way.</li>
 *   <li><b>Correct</b>: the named cause has the expected kind and service, and the expected change id when the case
 *       has one. For a case with no findable cause, correct means naming nothing (abstaining).</li>
 *   <li><b>Partial</b> (scored apart, never counted as correct): the right service was named, or a RULED_OUT finding
 *       dismissed the case's bait, the change a hasty investigator blames.</li>
 * </ul>
 * Rates: precision over trials that named a cause (and over LIKELY alone: what the label promises), recall over
 * trials of cases with a known cause, abstention over trials of cases without one. Each with its Wilson interval.
 */
public final class ReplayGrader {

    /** What a correct investigation names. {@code bait} may be null. */
    public record Expected(String kind, String service, String changeId, boolean unresolvable, String bait) { }

    /** A cause as a report (or a responder) names it. */
    public record Named(String kind, String service, String changeId) {

        @Override
        public String toString() {
            return kind + " " + service + (changeId == null ? "" : " " + changeId);
        }
    }

    /** @param named the reported proposal, or null; {@code ruledOut} the statements of RULED_OUT findings */
    public record Outcome(String label, Named named, List<String> ruledOut) { }

    public record Grade(boolean named, boolean likely, boolean correct, boolean partial) { }

    /** One graded trial with what it took. Times are null when the event never happened. */
    public record Trial(Grade grade, boolean knownCause, Long firstUpdateMs, Long reportMs, double costUsd,
                        int modelCalls) { }

    public record Summary(int trials, Interval precision, Interval precisionLikely, Interval recall,
                          Interval abstention, int partial, Long medianFirstUpdateMs, Long medianReportMs,
                          double meanCostUsd, double meanModelCalls) { }

    private ReplayGrader() { }

    public static Grade grade(Expected expected, Outcome outcome) {
        boolean likely = "LIKELY".equals(outcome.label());
        boolean named = outcome.named() != null && (likely || "SUSPECTED".equals(outcome.label()));
        boolean correct = expected.unresolvable() ? !named : named && matches(outcome.named(), expected);
        boolean rightService = named && !expected.unresolvable()
                && outcome.named().service().equalsIgnoreCase(expected.service());
        boolean baitRuledOut = expected.bait() != null && outcome.ruledOut().stream()
                .anyMatch(s -> s.toUpperCase(Locale.ROOT).contains(expected.bait().toUpperCase(Locale.ROOT)));
        return new Grade(named, named && likely, correct, !correct && (rightService || baitRuledOut));
    }

    /** Kind and service, and the change id when one is expected. */
    public static boolean matches(Named named, Expected expected) {
        return named != null && !expected.unresolvable()
                && named.kind().equalsIgnoreCase(expected.kind())
                && named.service().equalsIgnoreCase(expected.service())
                && (expected.changeId() == null || expected.changeId().equalsIgnoreCase(named.changeId()));
    }

    public static Summary summarize(List<Trial> trials) {
        return new Summary(trials.size(),
                rate(trials, t -> t.grade().named(), t -> t.grade().correct()),
                rate(trials, t -> t.grade().likely(), t -> t.grade().correct()),
                rate(trials, Trial::knownCause, t -> t.grade().correct()),
                rate(trials, t -> !t.knownCause(), t -> t.grade().correct()),
                (int) trials.stream().filter(t -> t.grade().partial()).count(),
                median(trials.stream().map(Trial::firstUpdateMs).toList()),
                median(trials.stream().map(Trial::reportMs).toList()),
                trials.stream().mapToDouble(Trial::costUsd).average().orElse(0),
                trials.stream().mapToInt(Trial::modelCalls).average().orElse(0));
    }

    private static Interval rate(List<Trial> trials, Predicate<Trial> among, Predicate<Trial> success) {
        List<Trial> pool = trials.stream().filter(among).toList();
        return Wilson.of((int) pool.stream().filter(success).count(), pool.size());
    }

    private static Long median(List<Long> values) {
        List<Long> known = values.stream().filter(v -> v != null).sorted().toList();
        return known.isEmpty() ? null : known.get((known.size() - 1) / 2);
    }
}
