package com.agenticsystemdesign.agentsandharnesses;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code agent.*} settings in application.yaml. */
@ConfigurationProperties("agent")
public record AgentProperties(
        ModelSettings model,
        Ollama ollama,
        Anthropic anthropic,
        double budgetUsd,
        Duration connectTimeout,
        Duration responseTimeout,
        Retry retry,
        Map<String, Price> pricing,
        Limits limits,
        Tools tools,
        Context context,
        Sandbox sandbox,
        Workers workers,
        Workspace workspace,
        Publish publish,
        List<String> maintainers,
        Subagent subagent) {

    public record ModelSettings(String provider, String name, int contextWindow) { }

    public record Ollama(String baseUrl) { }

    public record Anthropic(String model, int contextWindow) { }

    public record Retry(int maxAttempts, Duration baseDelay, Duration maxDelay) { }

    /** US dollars per million tokens. */
    public record Price(double input, double output, double cacheRead, double cacheWrite, String note) { }

    public record Limits(int maxTurns, Duration softDeadline, Duration hardDeadline, int repeatNudgeAt,
                         int repeatStopAt, int repairLimit, int replyTokens) { }

    public record Tools(int maxParallel, int retryAttempts, Duration retryBaseDelay) { }

    public record Context(double compactAt, int minTurnsLeftToCompact, double minGain, int keepRecentExchanges,
                          int toolResultMaxChars) { }

    public record Sandbox(String image, Duration timeout, String memory, double cpus, int pidsLimit) { }

    public record Workers(boolean enabled, int count, Duration lease, Duration heartbeat, Duration reaperInterval,
                          Duration poll) { }

    public record Workspace(String root) { }

    public record Publish(List<String> allowedDestinations) { }

    public record Subagent(int maxTurns) { }
}
