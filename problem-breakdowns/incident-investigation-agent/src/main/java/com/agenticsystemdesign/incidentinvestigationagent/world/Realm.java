package com.agenticsystemdesign.incidentinvestigationagent.world;

import java.time.Instant;

/**
 * Whose world an investigation reads, and up to when. {@code live} is the demo's world read at the clock's now;
 * an eval case is a frozen snapshot read at its cutoff. Every source query adds {@code ts <= asOf}: an investigation
 * can't read past its clock, so a replay can't see the fix.
 *
 * @param asOf a replay's fixed clock; null for live (the clock's now at each query)
 */
public record Realm(String id, Instant asOf) {

    public static final String LIVE = "live";

    public static Realm live() {
        return new Realm(LIVE, null);
    }

    /** The instant this realm's queries stop at. */
    public Instant asOf(Instant now) {
        return asOf != null ? asOf : now;
    }
}
