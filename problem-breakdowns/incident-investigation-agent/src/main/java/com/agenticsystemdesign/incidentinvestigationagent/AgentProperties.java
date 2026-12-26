package com.agenticsystemdesign.incidentinvestigationagent;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ContextBudget;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code agent.*} settings in application.yaml. Every package reads its own section. */
@ConfigurationProperties("agent")
public record AgentProperties(
        Temporal temporal,
        Model model,
        Ollama ollama,
        Duration connectTimeout,
        Duration responseTimeout,
        Retry retry,
        Map<String, Price> pricing,
        Sources sources,
        Limits limits,
        Notify notifications,
        Context context,
        Intake intake,
        Sandbox sandbox,
        World world) {

    /**
     * @param heartbeatThrottle the most a worker waits between sending an activity's heartbeats, or null for the SDK's
     *                          (0.8 x the heartbeat timeout): a cancellation (the hard limit) reaches a running model
     *                          call with the next heartbeat sent
     */
    public record Temporal(String target, String namespace, boolean workersEnabled, Duration startupTimeout,
                           Duration heartbeatThrottle) { }

    /**
     * @param profile  the active profile's name (mixed | all-local | scripted)
     * @param profiles each profile's role table, keyed by role in lower case (lead, subagent, verifier, ...)
     * @param verifier whether investigations run the verifier step (a version flag, frozen at intake)
     */
    public record Model(String profile, Map<String, Map<String, RoleModel>> profiles, boolean verifier) { }

    /**
     * One role's model, and its context budget where it differs from {@code agent.context}.
     *
     * @param provider      scripted | ollama | anthropic
     * @param think         whether the model may reason before answering
     * @param effort        Anthropic's effort (low | medium | high), or null; ignored by the other providers
     * @param contextWindow null: {@code agent.context.context-window} (likewise compactAt, compactTo, replyTokens)
     */
    public record RoleModel(String provider, String model, boolean think, String effort, Integer contextWindow,
                            Integer compactAt, Integer compactTo, Integer replyTokens) {

        /** This role's budget: its own fields where set, the defaults elsewhere. */
        public ContextBudget budget(Context defaults) {
            return new ContextBudget(
                    contextWindow != null ? contextWindow : defaults.contextWindow(),
                    compactAt != null ? compactAt : defaults.compactAt(),
                    compactTo != null ? compactTo : defaults.compactTo(),
                    replyTokens != null ? replyTokens : defaults.replyTokens());
        }
    }

    public record Ollama(String baseUrl) { }

    public record Retry(int maxAttempts, Duration baseDelay, Duration maxDelay) { }

    /** US dollars per million tokens. */
    public record Price(double input, double output, double cacheRead, double cacheWrite, String note) { }

    /**
     * @param mode      fake | observability (metrics and logs from Prometheus and Loki)
     * @param timeout   one HTTP call to Prometheus or Loki (observability mode)
     * @param feedEvery how often rows that came due are pushed (observability mode)
     */
    public record Sources(String mode, String prometheusUrl, String lokiUrl, Duration timeout, Duration feedEvery) { }

    /**
     * The harness's limits on one investigation.
     *
     * @param softTime           after this: no new leads, the lead concludes
     * @param hardTime           after this: cancel, close the budget, report from saved findings
     * @param softBudgetFraction the share of the budget that is the soft limit
     * @param maxModelCalls      every role's calls together, counted on the budget row
     * @param repairLimit        malformed or refused tool calls in a row before the loop stops
     */
    public record Limits(Duration softTime, Duration hardTime, BigDecimal budgetUsd, double softBudgetFraction,
                         int maxModelCalls, int maxLeadSteps, int maxSubSteps, int repairLimit,
                         int maxLeadsPerRound, int maxRounds, int maxVerifyRounds) { }

    public record Notify(Duration updateInterval, Duration heartbeat) { }

    /**
     * The default context budget (a role's profile entry may override contextWindow, compactAt, compactTo and
     * replyTokens: see {@link ContextBudget}), and the cap on one tool result for every role.
     *
     * @param contextWindow Ollama's num_ctx, and the window the harness budgets for
     * @param compactAt     input tokens above which an author's context is compacted
     * @param compactTo     what compaction brings it under (hysteresis)
     * @param resultTokens  the cap on one tool result
     * @param replyTokens   output room one call reserves (its max_tokens)
     */
    public record Context(int contextWindow, int compactAt, int compactTo, int resultTokens, int replyTokens) { }

    /** @param hmacSecret blank: a random key per start */
    public record Intake(String hmacSecret, Duration correlationWindow) {

        @Override
        public String toString() {
            return "Intake[" + correlationWindow + "]"; // the secret stays out of every log
        }
    }

    public record Sandbox(String image, Duration timeLimit, boolean workerEnabled) { }

    /** @param today blank: the clock's time; else an ISO instant the world's clock is pinned to */
    public record World(boolean seed, String today) { }
}
