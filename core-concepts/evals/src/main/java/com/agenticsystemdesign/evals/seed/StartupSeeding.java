package com.agenticsystemdesign.evals.seed;

import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.calibrate.CalibrationSeeder;
import com.agenticsystemdesign.evals.evalset.CaseSeeder;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Seeds the shop, the eval set and the human labels at startup ({@code evals.seed-on-startup}), in that order: a
 * case's fixture hash names the policies in force on its date, so the shop comes first. Every seeder is idempotent;
 * tests call the ones they need.
 */
@Component
class StartupSeeding implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupSeeding.class);

    private final EvalsProperties props;
    private final ShopSeeder shop;
    private final CaseSeeder cases;
    private final CalibrationSeeder labels;

    StartupSeeding(EvalsProperties props, ShopSeeder shop, CaseSeeder cases, CalibrationSeeder labels) {
        this.props = props;
        this.shop = shop;
        this.cases = cases;
        this.labels = labels;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (props.seedOnStartup()) {
            shop.seed();
            cases.seed();
            labels.seed();
            log.info("seeded: [ShopSeeder, CaseSeeder, CalibrationSeeder]");
        }
    }
}
