package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Which {@link AgentVersion} serves each user: the configured one, unless the benchmark assigned a version to its
 * trial user. The context assembler reads it on every call.
 */
@Component
public class AgentVersions {

    private final AgentVersion configured;
    private final Map<String, AgentVersion> assigned = new ConcurrentHashMap<>();

    AgentVersions(AgentProperties properties) {
        var memory = properties.memory();
        this.configured = new AgentVersion("configured", memory.mode(), memory.preloadNotes());
    }

    public AgentVersion forUser(String userId) {
        return assigned.getOrDefault(userId, configured);
    }

    public void assign(String userId, AgentVersion version) {
        assigned.put(userId, version);
    }

    public AgentVersion configured() {
        return configured;
    }
}
