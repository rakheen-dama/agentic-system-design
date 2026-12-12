package com.agenticsystemdesign.llmfundamentals;

import java.time.Duration;
import java.time.LocalDate;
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
        Map<String, Price> pricing,
        Map<String, KvProfile> kvProfiles,
        Demo demo) {

    public record ModelSettings(String provider, String name, int contextWindow) { }

    public record Ollama(String baseUrl) { }

    public record Anthropic(String model, int contextWindow) { }

    public record Retry(int maxAttempts, Duration baseDelay, Duration maxDelay) { }

    /** US dollars per million tokens. */
    public record Price(double input, double output, double cacheRead, double cacheWrite, String note) {

        public static final Price ZERO = new Price(0, 0, 0, 0, "no price configured");
    }

    /** The architecture numbers that decide how much KV cache one token takes. */
    public record KvProfile(int fullAttentionLayers, int kvHeads, int headDim, int bytesPerValue, String source) { }

    public record Demo(LocalDate today, boolean allowLowerLimits) { }
}
