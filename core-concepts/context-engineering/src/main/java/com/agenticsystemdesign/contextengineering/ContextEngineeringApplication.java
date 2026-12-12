package com.agenticsystemdesign.contextengineering;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ContextEngineeringApplication {

    public static void main(String[] args) {
        SpringApplication.run(ContextEngineeringApplication.class, args);
    }
}
