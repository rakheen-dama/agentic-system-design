package com.agenticsystemdesign.incidentinvestigationagent;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * An agent that investigates production alerts at Marlow Market (a fictional online grocer): it reads metrics, errors,
 * logs, changes and code, delegates independent leads, verifies its cause and keeps responders posted in Slack. The
 * Hello Interview "Design an Incident Investigation Agent" breakdown as a reference build. See the module README.
 */
@SpringBootApplication
@EnableConfigurationProperties(AgentProperties.class)
public class IncidentInvestigationAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(IncidentInvestigationAgentApplication.class, args);
    }

    /** The system clock, wrapped by {@code world.WorldClock} (which tests and the demo may pin). */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
