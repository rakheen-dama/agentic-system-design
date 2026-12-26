package com.agenticsystemdesign.memory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The demo's day, with the real time of day. */
@Configuration(proxyBeanMethods = false)
class DemoClock {

    /** Never behind the database: started again the next morning, the app would be behind its own forget. */
    @Bean
    @DependsOnDatabaseInitialization
    Clock clock(Logins.Workshop workshop, JdbcClient assistant) {
        OffsetDateTime demo = workshop.today().atTime(LocalTime.now(ZoneOffset.UTC)).atOffset(ZoneOffset.UTC);
        Instant start = assistant.sql("""
                select greatest(:demo, (select max(said_at) from message), (select max(forgotten_at) from subject))""")
                .param("demo", demo).query(OffsetDateTime.class).single().toInstant();
        return Clock.offset(Clock.systemUTC(), Duration.between(Instant.now(), start));
    }
}
