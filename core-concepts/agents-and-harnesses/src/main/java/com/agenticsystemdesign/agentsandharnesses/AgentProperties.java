package com.agenticsystemdesign.agentsandharnesses;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code agent.*} settings in application.yaml. Read at intake and by activities; never by workflow code, which
 * gets what it needs frozen in its input ({@link com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec}) so a
 * config change can't make a replay diverge.
 */
@ConfigurationProperties("agent")
public record AgentProperties(
        Temporal temporal,
        ModelSettings model,
        Ollama ollama,
        Anthropic anthropic,
        double budgetUsd,
        Duration connectTimeout,
        Duration responseTimeout,
        Retry retry,
        Map<String, Price> pricing,
        Limits limits,
        Context context,
        Tools tools,
        Sandbox sandbox,
        Workspace workspace,
        Admission admission,
        Approval approval,
        People people,
        Subagent subagent,
        Evals evals) {

    /**
     * The limits a new run is given, frozen into its {@code TaskSpec} (at intake and by the task suite): a later
     * config change never reaches a run that has started. Its budget is {@link #runBudgetUsd()}, so a Claude run is
     * capped by the lower of the two caps. (Fully qualified: {@link Limits} here is the config's.)
     */
    public com.agenticsystemdesign.agentsandharnesses.contracts.Limits runLimits() {
        return new com.agenticsystemdesign.agentsandharnesses.contracts.Limits(limits.maxTurns(),
                (int) limits.softDeadline().toSeconds(), (int) limits.hardDeadline().toSeconds(), runBudgetUsd(),
                limits.repeatNudgeAt(), limits.repeatStopAt(), limits.repairLimit(), limits.replyTokens(),
                tools.maxParallel(), approval.timeout().toSeconds(),
                new com.agenticsystemdesign.agentsandharnesses.contracts.Limits.Subagent(subagent.maxTurns(),
                        subagent.budgetShare(), subagent.findingsMaxChars()));
    }

    /** A run's spend cap: {@code agent.budget-usd}, and never more than the opt-in Claude cap when Claude is the model. */
    public double runBudgetUsd() {
        return claude() ? Math.min(budgetUsd, anthropic.budgetUsd()) : budgetUsd;
    }

    /** A suite's spend cap: {@code agent.evals.budget-usd}, and never more than the opt-in Claude cap for Claude. */
    public double suiteBudgetUsd() {
        return claude() ? Math.min(evals.budgetUsd(), anthropic.suiteBudgetUsd()) : evals.budgetUsd();
    }

    private boolean claude() {
        return model != null && "anthropic".equals(model.provider());
    }

    /**
     * @param modelCallsPerSecond server-side activity rate limit on the {@code model-calls} task queue
     * @param startupTimeout      how long the workers wait for the Temporal frontend at startup
     */
    public record Temporal(String target, String namespace, boolean workersEnabled, Duration startupTimeout,
                           double modelCallsPerSecond) { }

    public record ModelSettings(String provider, String name, int contextWindow, boolean think) { }

    public record Ollama(String baseUrl) { }

    public record Anthropic(String model, int contextWindow, double budgetUsd, double suiteBudgetUsd) { }

    /** In-process retries, only for responses that cost nothing (429/529, connection refused). */
    public record Retry(int maxAttempts, Duration baseDelay, Duration maxDelay) { }

    /** US dollars per million tokens. */
    public record Price(double input, double output, double cacheRead, double cacheWrite, String note) { }

    /** Defaults for {@link com.agenticsystemdesign.agentsandharnesses.contracts.Limits}, frozen per run at intake. */
    public record Limits(int maxTurns, Duration softDeadline, Duration hardDeadline, int repeatNudgeAt,
                         int repeatStopAt, int repairLimit, int replyTokens) { }

    /**
     * @param compactAt              share of the window the prompt may fill before compaction is considered
     * @param minTurnsLeftToCompact  compaction only pays if at least this many turns remain
     * @param minGain                compaction must free at least this share of the window
     * @param keepRecentExchanges    the newest exchanges always stay verbatim
     * @param artifactThresholdChars a longer tool result becomes an artifact with an excerpt
     */
    public record Context(double compactAt, int minTurnsLeftToCompact, double minGain, int keepRecentExchanges,
                          int artifactThresholdChars) { }

    /** @param maxParallel read-only calls of one turn run at once: at least 1, checked at startup */
    public record Tools(int maxParallel) {
        public Tools {
            if (maxParallel < 1) {
                throw new IllegalArgumentException("agent.tools.max-parallel must be at least 1, not " + maxParallel);
            }
        }
    }

    /**
     * @param runtime runc (shared kernel) or runsc (gVisor)
     * @param disk    the size of the tmpfs a job runs its copy in (its disk cap), e.g. 64m
     */
    public record Sandbox(String image, String runtime, String user, Duration timeout, String memory, double cpus,
                          int pidsLimit, String disk) { }

    public record Workspace(Path root) { }

    public record Admission(int slotsPerRequester) { }

    /** @param destination the only branch a change may be published to: policy, never the model's choice */
    public record Approval(Duration timeout, String destination) { }

    /** Identity is a request header here; production uses OIDC. */
    public record People(List<String> maintainers, List<String> triagers, String suiteBot) { }

    /** @param budgetShare share of the parent's remaining budget the subagent may spend */
    public record Subagent(int maxTurns, double budgetShare, int findingsMaxChars) { }

    /**
     * @param issues    the saved issues a suite runs by default
     * @param budgetUsd hard cap on one suite's spend, every run's retries and subagents included
     */
    public record Evals(List<String> issues, int repeats, double budgetUsd, Path outputDir) { }
}
