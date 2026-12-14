package com.agenticsystemdesign.incidentinvestigationagent.world;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * The world's "now": the live realm's clock and when a demo incident starts. Pinned by {@code agent.world.today}
 * (an ISO instant) or by a test ({@link #pin}); otherwise the system clock.
 */
@Component
public class WorldClock {

    private final Clock clock;
    private volatile Instant pinned;

    WorldClock(Clock clock, AgentProperties properties) {
        this.clock = clock;
        String today = properties.world().today();
        this.pinned = today == null || today.isBlank() ? null : Instant.parse(today.trim());
    }

    public Instant now() {
        Instant p = pinned;
        return p != null ? p : clock.instant();
    }

    public void pin(Instant at) {
        pinned = at;
    }

    /** Moves a pinned clock forward (a test lets the incident unfold). */
    public void advance(Duration by) {
        pinned = now().plus(by);
    }

    public void unpin() {
        pinned = null;
    }
}
