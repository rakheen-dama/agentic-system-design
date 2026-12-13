package com.agenticsystemdesign.supportagent.commerce;

import com.agenticsystemdesign.supportagent.AgentProperties;
import com.agenticsystemdesign.supportagent.AgentProperties.CommerceSettings.Endpoint;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Faults the fake commerce system can be told to show, for the demo and the tests. Starts from {@code agent.faults}
 * and {@code agent.commerce.endpoint}; tests and the demo's fault endpoint change them at run time.
 */
@Component
public class CommerceFaults {

    private final AtomicInteger loseResponses = new AtomicInteger();
    private final AtomicBoolean crashAfterCommit = new AtomicBoolean();
    private volatile Duration pendingFor;
    private volatile Endpoint endpoint;

    CommerceFaults(AgentProperties properties) {
        loseResponses.set(properties.faults().loseResponseAfterCommit());
        crashAfterCommit.set(properties.faults().crashAfterCommit());
        pendingFor = properties.faults().pendingFor();
        endpoint = properties.commerce().endpoint();
    }

    /** The next {@code n} refund submissions commit and then lose their response. */
    public void loseNextResponses(int n) {
        loseResponses.set(n);
    }

    /** The next refund submission commits and then halts the JVM (a crashed worker). Demo only. */
    public void crashAfterNextCommit() {
        crashAfterCommit.set(true);
    }

    /** Refunds stay PENDING this long before they settle. */
    public void pendingFor(Duration duration) {
        pendingFor = duration;
    }

    public void useEndpoint(Endpoint e) {
        endpoint = e;
    }

    /** Back to no faults and the dedupe endpoint. */
    public void clear() {
        loseResponses.set(0);
        crashAfterCommit.set(false);
        pendingFor = Duration.ZERO;
        endpoint = Endpoint.DEDUPE;
    }

    Endpoint endpoint() {
        return endpoint;
    }

    Duration pendingFor() {
        return pendingFor;
    }

    boolean takeLoseResponse() {
        return loseResponses.getAndUpdate(n -> Math.max(0, n - 1)) > 0;
    }

    boolean takeCrash() {
        return crashAfterCommit.getAndSet(false);
    }
}
