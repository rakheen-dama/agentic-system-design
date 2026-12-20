package com.agenticsystemdesign.parallelization;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The module's own settings under {@code agent.*}; {@code AgentProperties} holds the gateway's. */
@ConfigurationProperties("agent")
public record ParallelizationProperties(FanOut fanOut, Review review, Vote vote) {

    /**
     * @param slots          how many branches of one request may call the model at the same time
     * @param branchDeadline for one branch, from when it gets a slot; retries included
     * @param groupDeadline  for the whole request
     */
    public record FanOut(int slots, Duration branchDeadline, Duration groupDeadline) { }

    /** @param minimumSections with fewer sections reviewed than this, there is no verdict */
    public record Review(int minimumSections) { }

    /** @param votes how many votes are asked for; more than half of these decide */
    public record Vote(int votes) { }
}
