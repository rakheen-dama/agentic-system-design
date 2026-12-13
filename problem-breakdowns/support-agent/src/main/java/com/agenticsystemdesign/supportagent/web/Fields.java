package com.agenticsystemdesign.supportagent.web;

/** Request field checks shared by the controllers (a failure is a 400). */
final class Fields {

    static final int MAX_ID = 100;
    static final int MAX_MESSAGE = 4000;
    static final int MAX_EVIDENCE = 1000; // the evidence table's check

    static String required(String value, String name, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        if (value.length() > maxLength) {
            throw new IllegalArgumentException(name + " is longer than " + maxLength + " characters");
        }
        return value.strip();
    }

    /** The SSE resume point: the {@code Last-Event-ID} header, else {@code ?after=}, else the whole history. */
    static Long resumeAfter(Long lastEventId, Long after) {
        Long seq = lastEventId != null ? lastEventId : after;
        if (seq != null && seq < 0) {
            throw new IllegalArgumentException("Last-Event-ID must not be negative");
        }
        return seq;
    }

    private Fields() {
    }

    /** When the caller's JWT expires (an SSE stream ends then at the latest). */
    static java.time.Instant expiry(java.security.Principal principal) {
        if (principal instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwt
                && jwt.getToken().getExpiresAt() != null) {
            return jwt.getToken().getExpiresAt();
        }
        throw new IllegalStateException("a stream needs a bearer token with an expiry");
    }
}
