package com.agenticsystemdesign.parallelization.gateway;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code agent.*} settings in application.yaml. {@link GatewayConfig} builds the model and its gateway from them, and
 * {@code RequestSetup} the gateway of a request with demo faults. The classes they build refuse a budget, step cap, window
 * or price that isn't a finite number above zero, so the app doesn't start with one.
 *
 * @param budgetUsd the most one run may spend
 * @param maxSteps  the most model calls one run may make, retries included
 */
@ConfigurationProperties("agent")
public record AgentProperties(ModelSettings model, Ollama ollama, double budgetUsd, int maxSteps,
                              Duration connectTimeout, Duration responseTimeout, Retry retry) {

    /** @param contextWindow input plus reply, in tokens */
    public record ModelSettings(String provider, String name, int contextWindow, Price price) { }

    public record Ollama(String baseUrl) { }
}
