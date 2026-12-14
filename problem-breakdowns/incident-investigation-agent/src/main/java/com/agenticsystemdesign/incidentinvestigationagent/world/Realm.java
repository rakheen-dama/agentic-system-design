package com.agenticsystemdesign.incidentinvestigationagent.world;

import java.time.Instant;

/**
 * Whose world an investigation reads, and up to when. {@code live} is the demo's world read at the clock's now;
 * an eval case is a frozen snapshot read at its cutoff. Every source query adds {@code ts <= asOf}: an investigation
 * can't read past its clock, so a replay can't see the fix.
 *
 * <p>A demo start gets a fresh live world, {@code live-<epoch second>}: scenarios write two hours of history before
 * the alert, so incidents started minutes apart in one realm would overlay each other's signals and changes. Laptop
 * stand-in: production has one world, and its history is real.
 *
 * @param asOf a replay's fixed clock; null for live (the clock's now at each query)
 */
public record Realm(String id, Instant asOf) {

    public static final String LIVE = "live";

    /** {@code live} or a demo start's fresh live world ({@code live-...}). */
    public static boolean isLive(String id) {
        return LIVE.equals(id) || id.startsWith(LIVE + "-");
    }

    public static Realm live() {
        return new Realm(LIVE, null);
    }

    /** The instant this realm's queries stop at. */
    public Instant asOf(Instant now) {
        return asOf != null ? asOf : now;
    }
}
