package com.agenticsystemdesign.humanintheloop.web;

import com.agenticsystemdesign.humanintheloop.card.Person;
import com.agenticsystemdesign.humanintheloop.policy.Role;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Who is deciding: looked up from the token on every request, never read from the body. */
@Component
@EnableConfigurationProperties(People.Desk.class)
class People {

    /** The {@code desk.*} settings. A card waits for {@code expiry}; a request may ask for less, never for more. */
    @ConfigurationProperties("desk")
    record Desk(Duration expiry, List<Colleague> people) {
        record Colleague(String name, Role role, String token) {

            @Override
            public String toString() {
                return "Colleague[name=" + name + ", role=" + role + ", token=(not shown)]";
            }
        }
    }

    private static final String BEARER = "Bearer ";

    private final Desk desk;

    People(Desk desk) {
        this.desk = desk;
    }

    /** @throws ResponseStatusException 401 for anybody else */
    Person from(String authorization) {
        if (authorization != null && authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            byte[] token = authorization.substring(BEARER.length()).getBytes(StandardCharsets.UTF_8);
            for (Desk.Colleague c : desk.people()) {
                // A token that isn't configured belongs to nobody, also if somebody sends an empty one.
                if (!c.token().isBlank()
                        && MessageDigest.isEqual(c.token().getBytes(StandardCharsets.UTF_8), token)) {
                    return new Person(c.name(), c.role());
                }
            }
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "a token of the box office's staff is needed");
    }
}
