package com.agenticsystemdesign.reflection.version;

import com.agenticsystemdesign.reflection.check.CodeFailure;
import com.agenticsystemdesign.reflection.critic.Finding;
import com.agenticsystemdesign.reflection.critic.Review;
import com.agenticsystemdesign.reflection.version.VersionOrder.Standing;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Every version of a run, and which one is the best so far.
 *
 * <p>A finding belongs to the run, not to the version it was raised on: it is open on every version whose text has the
 * quoted words. So asking the critic again closes nothing, and a fault noticed late counts against the versions that
 * had it all along.
 */
public final class VersionHistory {

    private final List<Version> versions = new ArrayList<>();
    private Version best;
    private int revisionsWithoutProgress;

    public void add(String text, Set<CodeFailure> failures, Review review) {
        Version newest = new Version(versions.size() + 1, text, failures, review);
        Version before = best;
        versions.add(newest);
        best = findBest();
        revisionsWithoutProgress = best == before ? revisionsWithoutProgress + 1 : 0;
    }

    /**
     * From the best version so far, moves on only to a better one: giving it up for a trade-off could bring back a
     * fault it had mended. Looks at all versions each time: the newest review may have found a fault that the best one
     * shares, and a version that lost before can win now.
     */
    private Version findBest() {
        Version held = best == null ? versions.getFirst() : best;
        for (Version next : versions) {
            if (VersionOrder.better(standing(next), standing(held))) {
                held = next;
            }
        }
        return held;
    }

    private Standing standing(Version version) {
        return new Standing(version.failures(), open(version));
    }

    /** What judgement left open about this version, by everything the run knows now. */
    public Set<OpenPoint> open(Version version) {
        Set<OpenPoint> open = new LinkedHashSet<>();
        findingsIn(version).forEach(f -> open.add(new OpenPoint(OpenPoint.Kind.FINDING, f.criterion(), f.factId())));
        // It points at no text, so it marks all versions alike: it picks no winner, and the run can't end as PASSED.
        versions.stream().flatMap(v -> v.review().unproven().stream())
                .forEach(u -> open.add(new OpenPoint(OpenPoint.Kind.UNPROVEN, u.criterion(), u.factId())));
        if (version.failures().isEmpty() && !version.review().readable()) {
            open.add(OpenPoint.NOT_REVIEWED);
        }
        return open;
    }

    /** The findings of the whole run that apply to this version, in the order they were raised. */
    public List<Finding> findingsIn(Version version) {
        return versions.stream().flatMap(v -> v.review().findings().stream())
                .filter(f -> f.appliesTo(version.text())).toList();
    }

    public List<Version> versions() {
        return List.copyOf(versions);
    }

    public Version best() {
        return best;
    }

    /** The last version, if it isn't the best one. Its review can still have made an earlier version the best. */
    public Optional<Version> rejected() {
        return Optional.of(versions.getLast()).filter(newest -> newest != best);
    }

    /** How many revisions in a row left the best version unchanged. */
    public int revisionsWithoutProgress() {
        return revisionsWithoutProgress;
    }

    /** Why this version is the best one, or why it isn't. */
    public String explain(Version version) {
        return version == best ? "the best one"
                : VersionOrder.whyNot(standing(version), standing(best), best.number());
    }
}
