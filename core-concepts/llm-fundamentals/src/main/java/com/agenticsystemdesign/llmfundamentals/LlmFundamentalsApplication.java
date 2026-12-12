package com.agenticsystemdesign.llmfundamentals;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class LlmFundamentalsApplication {

    public static void main(String[] args) {
        SpringApplication.run(LlmFundamentalsApplication.class, args);
    }
}
