package com.agenticsystemdesign.evals.seed;

import com.agenticsystemdesign.evals.EvalsProperties;
import java.util.Comparator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.ClassUtils;
import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Seeds the shop, the eval set and the human labels at startup ({@code evals.seed-on-startup}). */
@Component
class StartupSeeding implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupSeeding.class);

    private final EvalsProperties props;
    private final List<Seeder> seeders;

    StartupSeeding(EvalsProperties props, List<Seeder> seeders) {
        this.props = props;
        this.seeders = seeders;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (props.seedOnStartup()) {
            List<Seeder> ordered = seeders.stream().sorted(Comparator.comparingInt(Seeder::order)).toList();
            ordered.forEach(Seeder::seed);
            log.info("seeded: {}", ordered.stream().map(s -> ClassUtils.getUserClass(s).getSimpleName()).toList());
        }
    }
}
