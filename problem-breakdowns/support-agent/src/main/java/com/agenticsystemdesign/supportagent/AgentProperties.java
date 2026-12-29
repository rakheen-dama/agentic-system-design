package com.agenticsystemdesign.supportagent;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

/** The {@code agent.*} settings in application.yaml. Every package reads its own section. */
@ConfigurationProperties("agent")
public record AgentProperties(
        Temporal temporal,
        ModelSettings model,
        Routes routes,
        Ollama ollama,
        Anthropic anthropic,
        Duration connectTimeout,
        Duration responseTimeout,
        Retry retry,
        Map<String, Price> pricing,
        @Name("case") CaseLimits caseLimits,
        ContextSettings context,
        ResolutionSettings resolution,
        PolicySettings policy,
        CommerceSettings commerce,
        Identity identity,
        People people,
        Faults faults,
        Evals evals) {

    public record Temporal(String target, String namespace, boolean workersEnabled, Duration startupTimeout) { }

    /** @param replyTokens output room an agent call reserves (thinking included) */
    public record ModelSettings(String provider, String name, int contextWindow, int replyTokens) { }

    public record Routes(Route cheap, Route strong) { }

    public record Route(boolean think) { }

    public record Ollama(String baseUrl) { }

    public record Anthropic(String model, int contextWindow, BigDecimal caseBudgetUsd, BigDecimal suiteBudgetUsd) { }

    public record Retry(int maxAttempts, Duration baseDelay, Duration maxDelay) { }

    /** US dollars per million tokens. */
    public record Price(double input, double output, double cacheRead, double cacheWrite, String note) { }

    /** {@code agent.case}: the harness's limits on one case. */
    public record CaseLimits(BigDecimal budgetUsd, int maxSteps, Duration turnTimeout, int repairLimit,
                             int repeatNudgeAt, int repeatStopAt, int stalledTurns, int continueAsNewAfter) { }

    /** Block window thresholds in estimated tokens, and how much the preload summarises. */
    public record ContextSettings(int compactAt, int trimTo, int recentOrders, int pastCases) { }

    public record ResolutionSettings(Duration checkTtl, BigDecimal autoApproveMaxUsd, int maxRefunds30d,
                                     BigDecimal monthlyExposureUsd) { }

    public record PolicySettings(int candidates, int topK) { }

    public record CommerceSettings(Endpoint endpoint) {
        public enum Endpoint { DEDUPE, LEGACY }
    }

    public record Identity(String jwtSecret, Duration tokenTtl, boolean devTokens) {

        @Override
        public String toString() {
            return "Identity[" + tokenTtl + ", devTokens=" + devTokens + "]"; // the secret stays out of every log
        }
    }

    public record People(List<String> reps, List<String> experts) { }

    public record Faults(int loseResponseAfterCommit, boolean crashAfterCommit, Duration pendingFor) { }

    public record Evals(String outputDir, BigDecimal budgetUsd) { }
}
