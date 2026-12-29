package com.agenticsystemdesign.codereviewbot;

import com.agenticsystemdesign.codereviewbot.gateway.ContextBudget;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code agent.*} settings in application.yaml.
 *
 * @param shadowVersion a version that also reviews every request, without posting; blank: none
 */
@ConfigurationProperties("agent")
public record AgentProperties(Temporal temporal, Model model, Ollama ollama, Duration connectTimeout,
                              Duration responseTimeout, Retry retry, Map<String, Price> pricing, Limits limits,
                              Context context, Github github, Sandbox sandbox, Evals evals, String shadowVersion) {

    /** @param heartbeatThrottle the most a worker waits between sending heartbeats, or null for the SDK's own */
    public record Temporal(String target, String namespace, boolean workersEnabled, Duration startupTimeout,
                           Duration heartbeatThrottle) { }

    /** @param profiles each profile's role table, keyed by role in lower case (reviewer, verifier) */
    public record Model(String profile, Map<String, Map<String, RoleModel>> profiles) { }

    /**
     * @param provider scripted | ollama | anthropic
     * @param effort   Anthropic's effort (low | medium | high), or null
     */
    public record RoleModel(String provider, String model, boolean think, String effort, Integer contextWindow,
                            Integer replyTokens) {

        /** This role's budget: its own fields where set, the defaults elsewhere. */
        public ContextBudget budget(Context defaults) {
            return new ContextBudget(contextWindow != null ? contextWindow : defaults.contextWindow(),
                    replyTokens != null ? replyTokens : defaults.replyTokens());
        }
    }

    public record Ollama(String baseUrl) { }

    public record Retry(int maxAttempts, Duration baseDelay, Duration maxDelay) { }

    /** US dollars per million tokens. */
    public record Price(double input, double output, double cacheRead, double cacheWrite, String note) { }

    /**
     * The harness's limits on one review.
     *
     * @param verificationShare the part of the budget only the verifier can spend
     * @param softTime          after this the reviewer must conclude
     * @param hardTime          after this: stop, post what is verified, say the review is incomplete
     * @param repairLimit       malformed or refused tool calls in a row before a loop stops
     */
    public record Limits(BigDecimal budgetUsd, BigDecimal verificationShare, Duration softTime, Duration hardTime,
                         int maxReviewerCalls, int maxVerifierCalls, int maxVerifierSteps, int maxFindings,
                         int repairLimit) {

        public Limits {
            if (verificationShare.signum() <= 0 || verificationShare.compareTo(BigDecimal.ONE) >= 0) {
                throw new IllegalArgumentException("agent.limits.verification-share must be between 0 and 1");
            }
        }

        public BigDecimal verificationUsd() {
            return budgetUsd.multiply(verificationShare);
        }

        public BigDecimal reviewUsd() {
            return budgetUsd.subtract(verificationUsd());
        }
    }

    /** @param resultTokens the cap on one tool result */
    public record Context(int contextWindow, int resultTokens, int replyTokens) { }

    /**
     * @param webhookSecret blank: a random key per start
     * @param repositories  the folder of the bare git repositories
     */
    public record Github(String webhookSecret, String botLogin, String repositories) {

        @Override
        public String toString() {
            return "Github[" + botLogin + ", " + repositories + "]"; // the secret stays out of every log
        }
    }

    /** @param parallel trials side by side (a local model always gets one) */
    public record Evals(BigDecimal maxRunUsd, int parallel) { }

    public record Sandbox(String image, Duration timeLimit, boolean workerEnabled) { }
}
