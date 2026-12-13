package com.agenticsystemdesign.agentsandharnesses;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AgentsAndHarnessesApplication {

    public static void main(String[] args) {
        SpringApplication.run(AgentsAndHarnessesApplication.class, args);
    }
}
