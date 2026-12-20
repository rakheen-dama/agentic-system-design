package com.agenticsystemdesign.planning;

import com.agenticsystemdesign.planning.blind.BlindRunner;
import com.agenticsystemdesign.planning.desk.Backlog;
import com.agenticsystemdesign.planning.desk.Desk;
import com.agenticsystemdesign.planning.desk.Labeller;
import com.agenticsystemdesign.planning.factory.Factory;
import com.agenticsystemdesign.planning.factory.FactoryTools;
import com.agenticsystemdesign.planning.gateway.ModelGateway;
import com.agenticsystemdesign.planning.plan.PlanValidator;
import com.agenticsystemdesign.planning.plan.Tool;
import com.agenticsystemdesign.planning.planner.PlanPrompt;
import com.agenticsystemdesign.planning.planner.Planner;
import com.agenticsystemdesign.planning.run.Runs;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Puts the desk together. The same six tools go to the prompt, the validator, the desk and the blind runner. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DeskConfig.DeskProperties.class)
class DeskConfig {

    /** The {@code desk.*} settings in application.yaml. */
    @ConfigurationProperties("desk")
    record DeskProperties(int agePerTick, int maxReplans, int planTries) {

        /** A desk that may never ask for a plan would only hand jobs over: refused, so the app doesn't start. */
        DeskProperties {
            if (agePerTick < 0 || maxReplans < 0 || planTries < 1) {
                throw new IllegalArgumentException("desk needs age-per-tick and max-replans of 0 or more and "
                        + "plan-tries of 1 or more, not " + agePerTick + ", " + maxReplans + " and " + planTries);
            }
        }
    }

    @Bean
    Factory factory() {
        return new Factory();
    }

    @Bean
    Desk desk(Factory factory, ModelGateway gateway, Runs runs, DeskProperties settings) {
        List<Tool> tools = FactoryTools.of(factory);
        Planner planner = new Planner(gateway, new PlanPrompt(tools), new PlanValidator(tools), settings.planTries());
        return new Desk(tools, new Labeller(gateway), planner, new Backlog(settings.agePerTick()), runs,
                settings.maxReplans());
    }

    @Bean
    BlindRunner blindRunner(Factory factory) {
        return new BlindRunner(FactoryTools.of(factory));
    }
}
