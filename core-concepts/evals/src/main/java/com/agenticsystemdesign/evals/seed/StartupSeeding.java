package com.agenticsystemdesign.evals.seed;

import com.agenticsystemdesign.evals.EvalsProperties;
import java.util.Comparator;
import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Seeds the shop, the eval set and the human labels at startup ({@code evals.seed-on-startup}). */
@Component
class StartupSeeding implements ApplicationRunner {

    private final EvalsProperties props;
    private final List<Seeder> seeders;

    StartupSeeding(EvalsProperties props, List<Seeder> seeders) {
        this.props = props;
        this.seeders = seeders;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (props.seedOnStartup()) {
            seeders.stream().sorted(Comparator.comparingInt(Seeder::order)).forEach(Seeder::seed);
        }
    }
}
