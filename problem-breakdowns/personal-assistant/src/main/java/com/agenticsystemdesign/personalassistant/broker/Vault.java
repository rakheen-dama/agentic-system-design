package com.agenticsystemdesign.personalassistant.broker;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Component 8, the vault: each user's credentials for their connected apps (API tokens) and sites (session cookies).
 * Guarantee: <b>a credential is used only by the broker, only for its own user, and goes nowhere else</b>. It lives in
 * the control database, which no cell role can connect to; the broker reads it for one provider call and never puts it
 * in a result, a log line or an exception message. Laptop stand-in for a KMS-backed secrets store.
 */
@Component
class Vault {

    private final JdbcClient jdbc;

    Vault(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @param provider {@code calendar}, {@code mail} or {@code site:<host>}
     * @throws IllegalStateException if the user hasn't connected that account
     */
    String secret(String userId, String provider) {
        return jdbc.sql("select secret from vault_credentials where user_id = :user and provider = :provider")
                .param("user", userId).param("provider", provider).query(String.class).optional()
                .orElseThrow(() -> new IllegalStateException("no " + provider + " account connected"));
    }
}
