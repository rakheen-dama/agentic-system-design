package com.agenticsystemdesign.personalassistant.world;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.springframework.stereotype.Component;

/** The world's "today": pinned by {@code agent.world.today} (the demo, the tests), else the date in UTC. */
@Component
public class WorldClock {

    private final Clock clock;
    private final LocalDate pinned;

    WorldClock(Clock clock, AgentProperties properties) {
        this.clock = clock;
        String today = properties.world().today();
        this.pinned = today == null || today.isBlank() ? null : LocalDate.parse(today.trim());
    }

    public LocalDate today() {
        return pinned != null ? pinned : LocalDate.now(clock.withZone(ZoneOffset.UTC));
    }

    public Clock clock() {
        return clock;
    }
}
