package com.agenticsystemdesign.memory;

import com.agenticsystemdesign.memory.log.Tx;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.Instant;
import javax.sql.DataSource;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Four ways into the database, one for each kind of work, and what each may do stands in {@code V3__logins.sql}. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(Logins.Workshop.class)
class Logins {

    /** @param today the demo's day */
    @ConfigurationProperties("workshop")
    record Workshop(LocalDate today, String databaseUrl, Passwords passwords) {

        record Passwords(String assistant, String writer, String tidyUp, String eraser) {

            @Override
            public String toString() {
                return "Passwords[...]";
            }
        }
    }

    /** Reads everything, changes nothing. */
    @Bean
    JdbcClient assistant(Workshop workshop) {
        return JdbcClient.create(login(workshop, "assistant", workshop.passwords().assistant()));
    }

    /** Stores messages, files facts and remarks, and marks what a person has seen, struck or settled. */
    @Bean
    Tx writer(Workshop workshop) {
        return new Tx(login(workshop, "writer", workshop.passwords().writer()));
    }

    /** May only add remarks for the desk. */
    @Bean
    Tx tidyUp(Workshop workshop) {
        return new Tx(login(workshop, "tidy_up", workshop.passwords().tidyUp()));
    }

    /** Deletes sentences and seals subjects. */
    @Bean
    Tx eraser(Workshop workshop) {
        return new Tx(login(workshop, "eraser", workshop.passwords().eraser()));
    }

    private static DataSource login(Workshop workshop, String name, String password) {
        HikariConfig pool = new HikariConfig();
        pool.setPoolName(name);
        pool.setJdbcUrl(workshop.databaseUrl());
        pool.setUsername(name);
        pool.setPassword(password);
        pool.setMaximumPoolSize(5);
        pool.setMinimumIdle(0);
        pool.setConnectionTimeout(5_000);
        pool.setInitializationFailTimeout(-1); // the logins are there once the migrations have run
        pool.addDataSourceProperty("logServerErrorDetail", "false"); // a refused row stays out of our exceptions
        return new HikariDataSource(pool);
    }

    /** The demo's day with the real time: a message written after a click is later than the click. */
    @Bean
    Clock clock(Workshop workshop) {
        return new Clock() {
            @Override
            public Instant instant() {
                return workshop.today().atTime(LocalTime.now(ZoneOffset.UTC)).toInstant(ZoneOffset.UTC);
            }

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                throw new UnsupportedOperationException("the workshop has one clock");
            }
        };
    }
}
