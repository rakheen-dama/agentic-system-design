package com.agenticsystemdesign.supportagent.web;

import com.agenticsystemdesign.supportagent.AgentProperties.CommerceSettings.Endpoint;
import com.agenticsystemdesign.supportagent.commerce.CommerceFaults;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /demo/faults}: tells the fake commerce system to misbehave (demo step 8), {@code DELETE} puts it back.
 * Role REP, and only with dev tokens on (404 otherwise): a demo control, not part of the product.
 */
@RestController
@ConditionalOnBooleanProperty("agent.identity.dev-tokens")
class DemoFaults {

    /**
     * @param loseResponses    the next N refund submissions commit and then lose their response
     * @param crashAfterCommit the next refund submission commits and then halts the JVM
     * @param pendingSeconds   refunds stay PENDING this long
     * @param endpoint         {@code dedupe} or {@code legacy}
     */
    record Faults(Integer loseResponses, Boolean crashAfterCommit, Integer pendingSeconds, String endpoint) { }

    private final CommerceFaults faults;

    DemoFaults(CommerceFaults faults) {
        this.faults = faults;
    }

    @PostMapping("/demo/faults")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void set(@RequestBody Faults request) {
        if (request.loseResponses() != null) {
            faults.loseNextResponses(Math.max(0, request.loseResponses()));
        }
        if (Boolean.TRUE.equals(request.crashAfterCommit())) {
            faults.crashAfterNextCommit();
        }
        if (request.pendingSeconds() != null) {
            faults.pendingFor(Duration.ofSeconds(Math.max(0, request.pendingSeconds())));
        }
        if (request.endpoint() != null) {
            faults.useEndpoint(endpoint(request.endpoint()));
        }
    }

    private static Endpoint endpoint(String name) {
        for (Endpoint e : Endpoint.values()) {
            if (e.name().equalsIgnoreCase(name)) {
                return e;
            }
        }
        throw new IllegalArgumentException("endpoint must be dedupe or legacy");
    }

    @DeleteMapping("/demo/faults")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void clear() {
        faults.clear();
    }
}
