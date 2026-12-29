package com.agenticsystemdesign.supportagent.identity;

import com.agenticsystemdesign.supportagent.AgentProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /dev/token {subject, role}}: a token for someone the retailer knows. <b>Laptop stand-in</b> for the
 * retailer's identity provider, where the customer would sign in and the rep would use the company's SSO; it exists
 * only when {@code agent.identity.dev-tokens=true} (404 otherwise), and the app listens on loopback only.
 *
 * <p>It still refuses identities nobody has: a CUSTOMER must be in {@code commerce.customers}, a REP in
 * {@code agent.people.reps}, an EXPERT in {@code agent.people.experts} (400 otherwise).
 */
@RestController
@ConditionalOnBooleanProperty("agent.identity.dev-tokens")
class DevTokens {

    record TokenRequest(String subject, Role role) { }

    record TokenResponse(String accessToken, String tokenType, long expiresIn) {

        @Override
        public String toString() {
            return "TokenResponse[" + tokenType + ", " + expiresIn + "]"; // the token stays out of every log
        }
    }

    private final TokenService tokens;
    private final JdbcClient jdbc;
    private final AgentProperties.People people;

    DevTokens(TokenService tokens, JdbcClient jdbc, AgentProperties properties) {
        this.tokens = tokens;
        this.jdbc = jdbc;
        this.people = properties.people();
    }

    @PostMapping("/dev/token")
    TokenResponse mint(@RequestBody TokenRequest request) {
        if (request.subject() == null || request.role() == null || !exists(request.subject(), request.role())) {
            throw new IllegalArgumentException("unknown " + request.role() + " " + request.subject());
        }
        return new TokenResponse(tokens.mint(request.subject(), request.role()), "Bearer", tokens.ttl().toSeconds());
    }

    private boolean exists(String subject, Role role) {
        return switch (role) {
            case CUSTOMER -> jdbc.sql("select exists (select 1 from commerce.customers where customer_id = :id)")
                    .param("id", subject).query(Boolean.class).single();
            case REP -> people.reps().contains(subject);
            case EXPERT -> people.experts().contains(subject);
        };
    }
}
