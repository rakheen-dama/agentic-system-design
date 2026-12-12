package com.agenticsystemdesign.contextengineering;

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
        Context context,
        Demo demo) {

    public record ModelSettings(String provider, String name, int contextWindow) { }

    public record Ollama(String baseUrl) { }

    public record Anthropic(String model, int contextWindow) { }

    public record Retry(int maxAttempts, Duration baseDelay, Duration maxDelay) { }

    /** US dollars per million tokens. */
    public record Price(double input, double output, double cacheRead, double cacheWrite, String note) { }

    /**
     * @param compactAt           share of the window the active context may fill before it is compacted
     * @param replyTokens         output room every request keeps free
     * @param toolResultMaxTokens a tool result is cut to this size before it enters the conversation
     * @param repairLimit         failed tool calls in a row before the loop hands over to a person
     */
    public record Context(double compactAt, int replyTokens, int toolResultMaxTokens, int repairLimit) { }

    public record Demo(LocalDate today, boolean allowLowerLimits) { }
}
