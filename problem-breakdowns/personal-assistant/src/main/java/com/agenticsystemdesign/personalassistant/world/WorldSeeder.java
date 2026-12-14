package com.agenticsystemdesign.personalassistant.world;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** On start ({@code agent.world.seed}): the sites, and each of {@code agent.people.users} with their cell. */
@Component
@Order(0)
@ConditionalOnBooleanProperty("agent.world.seed")
class WorldSeeder implements ApplicationRunner {

    private final WorldSetup setup;
    private final AgentProperties properties;

    WorldSeeder(WorldSetup setup, AgentProperties properties) {
        this.setup = setup;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        setup.installSites();
        properties.people().users().forEach(id -> setup.install(Persona.of(id)));
    }
}
