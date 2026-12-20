package com.agenticsystemdesign.reflection.loop;

import com.agenticsystemdesign.reflection.check.Texts;
import com.agenticsystemdesign.reflection.critic.Finding;
import com.agenticsystemdesign.reflection.critic.Review;
import com.agenticsystemdesign.reflection.run.Run;
import com.agenticsystemdesign.reflection.version.StopReason;
import com.agenticsystemdesign.reflection.version.Version;
import com.agenticsystemdesign.reflection.version.VersionHistory;
import java.util.List;
import java.util.Set;

/**
 * One run, as the API shows it.
 *
 * @param returned   the version that is the result
 * @param best       the one {@code VersionOrder} keeps: always the result of the loop, not of the open loop
 * @param stopReason null for the open loop, which stops only because its rounds are up
 * @param open       what is still wrong, or in doubt, with the returned version
 */
public record RunReport(String runId, String strategy, List<VersionReport> versions, int returned, int best,
                        StopReason stopReason, StopReason.Status status, List<String> open, int calls,
                        double costUsd) {

    /** @param standing why it is the best version, or why it isn't */
    public record VersionReport(int number, String text, int words, List<String> failures, List<Finding> findings,
                                List<Review.Unproven> unproven, String standing) { }

    public static RunReport of(Run run, String strategy, VersionHistory history, Version returned, StopReason stop) {
        List<VersionReport> versions = history.versions().stream().map(v -> new VersionReport(v.number(), v.text(),
                Texts.countWords(v.text()), strings(v.failures()), v.review().findings(), v.review().unproven(),
                history.explain(v))).toList();
        Set<?> open = returned.failures().isEmpty() ? history.open(returned) : returned.failures();
        return new RunReport(run.id(), strategy, versions, returned.number(), history.best().number(), stop,
                stop == null ? null : stop.status(), strings(open), run.totals().calls(), run.totals().costUsd());
    }

    private static List<String> strings(Set<?> items) {
        return items.stream().map(Object::toString).toList();
    }

    public String text() {
        return versions.get(returned - 1).text();
    }
}
