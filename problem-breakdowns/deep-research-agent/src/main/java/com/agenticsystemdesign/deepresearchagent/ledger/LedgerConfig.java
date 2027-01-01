package com.agenticsystemdesign.deepresearchagent.ledger;

import java.util.Map;
import java.util.stream.Collectors;
import org.postgresql.util.PasswordUtil;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What the migration is told of the app's password: a hash. An error or the server's log can quote SQL. */
@Configuration(proxyBeanMethods = false)
class LedgerConfig {

    @Bean
    FlywayConfigurationCustomizer hashedPassword() {
        return flyway -> flyway.placeholders(flyway.getPlaceholders().entrySet().stream().collect(Collectors.toMap(
                Map.Entry::getKey, one -> PasswordUtil.encodeScramSha256(one.getValue().toCharArray()))));
    }
}
