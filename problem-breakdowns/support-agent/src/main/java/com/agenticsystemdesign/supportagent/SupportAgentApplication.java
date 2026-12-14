package com.agenticsystemdesign.supportagent;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@ConfigurationPropertiesScan
public class SupportAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(SupportAgentApplication.class, args);
    }

    /** Every "now" in the app (refund windows, check expiry, the world's dates). Tests may replace it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
