package com.agenticsystemdesign.supportagent.world;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** On startup: the policies and Dana's orders, if they aren't there yet. Runs before the policy indexer. */
@Component
@Order(0)
class WorldSeeder implements ApplicationRunner {

    private final World world;

    WorldSeeder(World world) {
        this.world = world;
    }

    @Override
    public void run(ApplicationArguments args) {
        world.seedPolicies();
        world.seedDana();
    }
}
