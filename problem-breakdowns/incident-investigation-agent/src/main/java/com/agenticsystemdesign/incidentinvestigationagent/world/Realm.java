package com.agenticsystemdesign.incidentinvestigationagent.world;

import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Whose world an investigation reads, and up to when. {@code live} is the demo's world read at the clock's now;
 * an eval case is a frozen snapshot read at its cutoff. Every source query adds {@code ts <= asOf}: an investigation
 * can't read past its clock, so a replay can't see the fix.
 *
 * <p>A demo start gets a live world of its own, {@code live-<epoch millis>-<4 hex digits>} ({@link #newLive}):
 * scenarios write two hours of history before the alert, so incidents started minutes (or milliseconds) apart in one
 * realm would overlay each other's signals and changes. {@link World#startInNewLiveRealm} refuses a name that already
 * holds an incident. Laptop stand-in: production has one world, and its history is real.
 *
 * @param asOf a replay's fixed clock; null for live (the clock's now at each query)
 */
public record Realm(String id, Instant asOf) {

    public static final String LIVE = "live";

    /** {@code live} or a demo start's fresh live world ({@code live-...}). */
    public static boolean isLive(String id) {
        return LIVE.equals(id) || id.startsWith(LIVE + "-");
    }

    /**
     * A new live realm's name: the start's epoch millis (so names sort by start) and a random suffix (so two starts in
     * the same millisecond, or under a pinned clock, still differ). Short, and a valid Prometheus and Loki label value.
     */
    public static String newLive(Instant startedAt) {
        return "%s-%d-%04x".formatted(LIVE, startedAt.toEpochMilli(), ThreadLocalRandom.current().nextInt(0x10000));
    }

    public static Realm live() {
        return new Realm(LIVE, null);
    }

    /** The instant this realm's queries stop at. */
    public Instant asOf(Instant now) {
        return asOf != null ? asOf : now;
    }
}
