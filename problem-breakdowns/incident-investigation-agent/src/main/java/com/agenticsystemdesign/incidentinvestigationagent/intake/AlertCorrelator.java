package com.agenticsystemdesign.incidentinvestigationagent.intake;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Whether a new alert is the same incident seen from another service. Pure. An alert joins an investigation when
 * all of these hold, else it opens a new one:
 * <ul>
 *   <li>the same realm (a replay never absorbs a live alert);</li>
 *   <li>the investigation hasn't finished (a finished one has reported; a new alert is a new question);</li>
 *   <li>its first alert fired within the correlation window of this one, either side;</li>
 *   <li>the same service, or one edge of the service graph apart, either way (checkout-api calls payments: a
 *       payments alert during a checkout investigation is most likely the same incident).</li>
 * </ul>
 * When several qualify, the one whose first alert is closest in time wins.
 */
public final class AlertCorrelator {

    /** A new alert. */
    public record Alert(String realm, String service, Instant triggeredAt) { }

    /** An investigation the alert might join, by its first (primary) alert. */
    public record Candidate(String investigationId, String realm, String service, Instant triggeredAt,
                            boolean finished) { }

    private final Duration window;

    public AlertCorrelator(Duration window) {
        this.window = window;
    }

    /**
     * @param neighbours the alert's service's one-hop neighbours in the catalog, both directions
     * @return the investigation the alert joins, or empty for a new one
     */
    public Optional<String> match(Alert alert, Set<String> neighbours, List<Candidate> candidates) {
        return candidates.stream()
                .filter(c -> c.realm().equals(alert.realm()) && !c.finished())
                .filter(c -> distance(alert, c).compareTo(window) <= 0)
                .filter(c -> c.service().equals(alert.service()) || neighbours.contains(c.service()))
                .min(Comparator.comparing(c -> distance(alert, c)))
                .map(Candidate::investigationId);
    }

    public Duration window() {
        return window;
    }

    private static Duration distance(Alert alert, Candidate c) {
        return Duration.between(c.triggeredAt(), alert.triggeredAt()).abs();
    }
}
