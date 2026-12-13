package com.agenticsystemdesign.evals;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code agent.*} settings in application.yaml. */
@ConfigurationProperties("agent")
public record AgentProperties(
        ModelSettings model,
        Ollama ollama,
        Anthropic anthropic,
        double budgetUsd,
        int maxSteps,
        Duration connectTimeout,
        Duration idleTimeout,
        Duration responseTimeout,
        Retry retry,
        Map<String, Price> pricing) {

    public record ModelSettings(String provider, String name, int contextWindow) { }

    public record Ollama(String baseUrl) { }

    public record Anthropic(String model, int contextWindow) { }

    public record Retry(int maxAttempts, Duration baseDelay, Duration maxDelay) { }

    /** US dollars per million tokens. */
    public record Price(double input, double output, double cacheRead, double cacheWrite, String note) { }

}
