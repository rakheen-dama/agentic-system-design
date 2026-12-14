package com.agenticsystemdesign.personalassistant.identity;

import static jakarta.servlet.DispatcherType.ASYNC;
import static jakarta.servlet.DispatcherType.ERROR;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Component 1, identity. Guarantee: <b>the user comes only from a verified token</b>. Every request but the
 * static page and the dev token endpoint needs a bearer JWT signed with the app's key, issued by
 * {@link TokenService}, not expired; its {@code sub} is the user and its {@code role} decides which paths it may call.
 * No request body or header names the user: controllers take the id from the token and open only that user's cell
 * ({@code CellRegistry.cell(userId)}), whose database holds nothing of anyone else's.
 *
 * <p>Stateless (no session, so no CSRF token: a bearer token isn't sent by the browser on its own). Paths nobody
 * listed are denied.
 */
@Configuration(proxyBeanMethods = false)
class IdentityConfig {

    @Bean
    SecurityFilterChain api(HttpSecurity http, JwtAuthenticationConverter roles) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(rs -> rs.jwt(jwt -> jwt.jwtAuthenticationConverter(roles)))
                .authorizeHttpRequests(paths -> paths
                        // An SSE stream's async dispatch and an error page continue a request already authorized.
                        .dispatcherTypeMatchers(ASYNC, ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/*.js", "/*.css").permitAll()
                        .requestMatchers(HttpMethod.POST, "/dev/token").permitAll() // exists only with dev tokens on
                        // The fake world's sites, for a person to look at (the agent reaches them only via the broker).
                        .requestMatchers(HttpMethod.GET, "/world/**").permitAll()
                        .requestMatchers("/messages", "/tasks/**", "/approvals/**", "/memory/**", "/feedback/**")
                        .hasRole(Role.USER.name())
                        .requestMatchers("/evals/**").hasRole(Role.REVIEWER.name())
                        .requestMatchers("/demo/**").hasRole(Role.REVIEWER.name()) // exists only with dev tokens on
                        .anyRequest().denyAll());
        return http.build();
    }

    /** {@code role: USER} becomes the authority {@code ROLE_USER}; {@code sub} stays the principal's name. */
    @Bean
    JwtAuthenticationConverter roles() {
        var authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("role");
        authorities.setAuthorityPrefix("ROLE_");
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtKey) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(jwtKey).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(TokenService.ISSUER)); // + expiry
        return decoder;
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey jwtKey) {
        return NimbusJwtEncoder.withSecretKey(jwtKey).algorithm(MacAlgorithm.HS256).build();
    }

    /**
     * {@code agent.identity.jwt-secret}, or a random 256-bit key when it is blank (tokens then die with the app).
     * Never logged.
     */
    @Bean
    SecretKey jwtKey(AgentProperties properties) {
        String configured = properties.identity().jwtSecret();
        byte[] key;
        if (configured == null || configured.isBlank()) {
            key = new byte[32];
            new SecureRandom().nextBytes(key);
        } else {
            key = configured.getBytes(StandardCharsets.UTF_8);
        }
        if (key.length < 32) {
            throw new IllegalStateException("agent.identity.jwt-secret must be at least 32 bytes for HS256");
        }
        return new SecretKeySpec(key, "HmacSHA256");
    }
}
