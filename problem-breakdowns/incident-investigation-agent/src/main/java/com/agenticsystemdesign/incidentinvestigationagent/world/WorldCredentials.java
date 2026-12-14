package com.agenticsystemdesign.incidentinvestigationagent.world;

import java.security.SecureRandom;
import java.util.HexFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The source systems' tokens, minted at every start with random values: a READ token, handed to the investigation
 * worker's sources and nothing else, and an OPERATE token (rollbacks), held by the operator side only (the demo).
 * Laptop stand-in for a secrets manager issuing a read-only role to the agent. Tokens are never logged.
 */
@Component
public class WorldCredentials {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final String readToken;
    private final String operatorToken;

    WorldCredentials(JdbcClient jdbc) {
        jdbc.sql("delete from world.credentials").update(); // tokens from an earlier start stop working
        this.readToken = mint(jdbc, "READ", "investigation-worker");
        this.operatorToken = mint(jdbc, "OPERATE", "on-call-operator");
    }

    /** For the investigation worker's sources. */
    public String readToken() {
        return readToken;
    }

    /** For people only (the demo's operator); never given to the investigation worker. */
    public String operatorToken() {
        return operatorToken;
    }

    private static String mint(JdbcClient jdbc, String scope, String holder) {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        String token = scope.toLowerCase() + "_" + HexFormat.of().formatHex(bytes);
        jdbc.sql("insert into world.credentials (token, scope, holder) values (:t, :s, :h)")
                .param("t", token).param("s", scope).param("h", holder).update();
        return token;
    }
}
