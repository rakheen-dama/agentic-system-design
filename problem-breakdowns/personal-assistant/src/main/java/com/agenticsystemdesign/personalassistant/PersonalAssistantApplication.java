package com.agenticsystemdesign.personalassistant;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * A personal assistant that chats with each user, uses their connected apps and a browser, and remembers them: the
 * Hello Interview "Design a Personal Assistant" breakdown as a reference build. See the module README.
 */
@SpringBootApplication
@EnableConfigurationProperties(AgentProperties.class)
public class PersonalAssistantApplication {

    public static void main(String[] args) {
        SpringApplication.run(PersonalAssistantApplication.class, args);
    }

    /** Every "now" in the app (key retention, approval waits, the world's dates). Tests may replace it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
