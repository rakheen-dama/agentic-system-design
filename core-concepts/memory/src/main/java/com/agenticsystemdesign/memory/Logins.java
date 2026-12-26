package com.agenticsystemdesign.memory;

import com.agenticsystemdesign.memory.log.Tx;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.LocalDate;
import java.util.Map;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.postgresql.util.PasswordUtil;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Four ways into the database, one for each kind of work, and what each may do stands in {@code V3__logins.sql}. A class
 * that writes has to name its login with {@code @Qualifier}: without one there is no candidate, and the app doesn't start.
 */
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
    JdbcClient assistant(JdbcTransactionManager assistantLogin) {
        return JdbcClient.create(assistantLogin.getDataSource());
    }

    @Bean
    JdbcTransactionManager assistantLogin(Workshop workshop) {
        return new JdbcTransactionManager(login(workshop, "assistant", workshop.passwords().assistant()));
    }

    /** What the assistant reads in one of these is all of one moment. */
    @Bean
    TransactionTemplate oneMoment(JdbcTransactionManager assistantLogin) {
        TransactionTemplate oneMoment = new TransactionTemplate(assistantLogin);
        oneMoment.setReadOnly(true);
        oneMoment.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return oneMoment;
    }

    /** Stores messages, files facts and remarks, and marks what a person has seen, struck or settled. */
    @Bean(defaultCandidate = false)
    Tx writer(Workshop workshop) {
        return new Tx(login(workshop, "writer", workshop.passwords().writer()));
    }

    /** May only add remarks for the desk. */
    @Bean(defaultCandidate = false)
    Tx tidyUpLogin(Workshop workshop) {
        return new Tx(login(workshop, "tidy_up", workshop.passwords().tidyUp()));
    }

    /** Deletes sentences and seals subjects. */
    @Bean(defaultCandidate = false)
    Tx eraser(Workshop workshop) {
        return new Tx(login(workshop, "eraser", workshop.passwords().eraser()));
    }

    /** V3 gets a hash of each password, and Postgres keeps it as it is. An error or the server's log can quote SQL. */
    @Bean
    FlywayConfigurationCustomizer hashedPasswords() {
        return flyway -> flyway.placeholders(flyway.getPlaceholders().entrySet().stream().collect(Collectors.toMap(
                Map.Entry::getKey, one -> PasswordUtil.encodeScramSha256(one.getValue().toCharArray()))));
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
}
