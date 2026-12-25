package com.agenticsystemdesign.memory.gateway;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code agent.*} settings in application.yaml. Only {@link GatewayConfig} reads them. The classes it builds refuse
 * a budget, step cap, window or price that isn't a finite number above zero, so the app doesn't start with one.
 *
 * @param budgetUsd the most one run may spend
 * @param maxSteps  the most model calls one run may make, retries included
 */
@ConfigurationProperties("agent")
public record AgentProperties(ModelSettings model, Ollama ollama, Anthropic anthropic, double budgetUsd, int maxSteps,
                              Duration connectTimeout, Duration responseTimeout, Retry retry) {

    /** @param contextWindow input plus reply, in tokens */
    public record ModelSettings(String provider, String name, int contextWindow, Price price) { }

    public record Ollama(String baseUrl) { }

    /** Claude is opt-in, for the exam's comparison: real money, at the prices of {@link ModelSettings}. */
    public record Anthropic(String apiKey, String baseUrl, String name) {

        @Override
        public String toString() {
            return "Anthropic[" + name + "]"; // the key stays out of every log
        }
    }
}
