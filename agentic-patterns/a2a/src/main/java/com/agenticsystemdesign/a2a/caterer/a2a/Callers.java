package com.agenticsystemdesign.a2a.caterer.a2a;

import com.agenticsystemdesign.a2a.caterer.CatererHouse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Who is calling: the organisation a bearer token was given to. The protocol leaves this to the server. */
@Component
public class Callers {

    private static final String BEARER = "Bearer ";

    private final Map<String, String> tokens;
    private final String staffToken;
    private final Map<String, AtomicInteger> requestsLeft = new ConcurrentHashMap<>();

    public Callers(CatererHouse.Settings settings) {
        this.tokens = settings.callers();
        this.staffToken = settings.staffToken();
    }

    /** Empty when the header holds no token that is valid now. */
    Optional<String> identify(String authorization) {
        return tokens.entrySet().stream().filter(e -> holds(authorization, e.getValue())).map(Map.Entry::getKey).findAny()
                .filter(caller -> {
                    AtomicInteger left = requestsLeft.get(caller); // once: a reset may come in between
                    return left == null || left.getAndDecrement() > 0;
                });
    }

    /** The kitchen's own people are no caller, and a caller is none of them: 403 for a caller, 401 for anybody else. */
    public void requireStaff(String authorization) {
        if (!holds(authorization, staffToken)) {
            throw new ResponseStatusException(tokens.values().stream().anyMatch(token -> holds(authorization, token))
                    ? HttpStatus.FORBIDDEN : HttpStatus.UNAUTHORIZED);
        }
    }

    private static boolean holds(String authorization, String token) {
        return authorization != null && MessageDigest.isEqual( // constant time
                authorization.getBytes(StandardCharsets.UTF_8), (BEARER + token).getBytes(StandardCharsets.UTF_8));
    }

    /** For the demo: this caller's token stops working after that many more requests. */
    public void withdrawAfter(String caller, int requests) {
        requestsLeft.put(caller, new AtomicInteger(requests));
    }

    public void restore() {
        requestsLeft.clear();
    }
}
