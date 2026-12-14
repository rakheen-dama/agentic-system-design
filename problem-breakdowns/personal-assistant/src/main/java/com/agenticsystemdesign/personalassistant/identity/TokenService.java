package com.agenticsystemdesign.personalassistant.identity;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import java.time.Duration;
import java.time.Instant;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

/**
 * Mints the app's access tokens: HS256 JWTs whose {@code sub} is the principal id and whose {@code role} claim is
 * one of {@link Role}. Only {@link IdentityConfig}'s decoder accepts them (same key, same issuer, not expired).
 */
@Component
public class TokenService {

    static final String ISSUER = "personal-assistant";

    private final JwtEncoder encoder;
    private final Duration ttl;

    TokenService(JwtEncoder encoder, AgentProperties properties) {
        this.encoder = encoder;
        this.ttl = properties.identity().tokenTtl();
    }

    public String mint(String subject, Role role) {
        Instant now = Instant.now(); // the decoder checks expiry against the wall clock, so mint with it too
        var claims = JwtClaimsSet.builder()
                .issuer(ISSUER).subject(subject).claim("role", role.name())
                .issuedAt(now).expiresAt(now.plus(ttl))
                .build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    public Duration ttl() {
        return ttl;
    }
}
