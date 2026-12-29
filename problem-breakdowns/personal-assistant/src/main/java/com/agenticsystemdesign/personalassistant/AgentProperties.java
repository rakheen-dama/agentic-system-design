package com.agenticsystemdesign.personalassistant;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code agent.*} settings in application.yaml. Every package reads its own section. */
@ConfigurationProperties("agent")
public record AgentProperties(
        Temporal temporal,
        ModelSettings model,
        Thinking thinking,
        Ollama ollama,
        Anthropic anthropic,
        Duration connectTimeout,
        Duration responseTimeout,
        Retry retry,
        Map<String, Price> pricing,
        TaskLimits task,
        UserLimits user,
        ContextSettings context,
        MemorySettings memory,
        Egress egress,
        WorldSettings world,
        Identity identity,
        People people,
        Evals evals) {

    public record Temporal(String target, String namespace, boolean workersEnabled, Duration startupTimeout) { }

    /** @param replyTokens output room an agent call reserves (thinking included) */
    public record ModelSettings(String provider, String name, int contextWindow, int replyTokens) { }

    /** Whether each kind of call may reason first. Off by default: a reply must start streaming within seconds. */
    public record Thinking(boolean agent, boolean router, boolean memory) { }

    public record Ollama(String baseUrl) { }

    public record Anthropic(String model, int contextWindow) { }

    public record Retry(int maxAttempts, Duration baseDelay, Duration maxDelay) { }

    /** US dollars per million tokens. */
    public record Price(double input, double output, double cacheRead, double cacheWrite, String note) { }

    /**
     * {@code agent.task}: the harness's limits on one task run.
     *
     * @param maxSteps     model calls in one run before the harness stops it and asks the user
     * @param runTimeout   active time of one run before the same
     * @param repairLimit  failed tool calls in a row before the same
     * @param approvalWait how long a task waits on an approval card before it re-checks the broker (a lost signal)
     */
    public record TaskLimits(BigDecimal budgetUsd, int maxSteps, Duration runTimeout, int repairLimit,
                             Duration approvalWait) { }

    /** {@code agent.user}: the cap on one user's routing and memory calls per day. */
    public record UserLimits(BigDecimal dailyBudgetUsd) { }

    /**
     * @param historyTokens  verbatim task history kept in a call (older steps leave the window, oldest first)
     * @param pageChars      characters of a page that go into a tool result; the rest stays in the artifact
     * @param recentMessages conversation messages the router sees
     */
    public record ContextSettings(int historyTokens, int pageChars, int recentMessages) { }

    /**
     * @param mode             PROFILE_AND_SEARCH (the lesson's great solution) or SEARCH_ONLY (its good solution): the
     *                         benchmark compares the two
     * @param profileTokens    the profile's budget: it is loaded into every call
     * @param preloadNotes     notes found by the task's goal and loaded before the first call (0: none)
     * @param searchK          excerpts one search returns
     * @param candidates       per search path (full text, vectors) before fusion
     * @param forgetSimilarity cosine similarity at which a new note counts as a forgotten one
     */
    public record MemorySettings(Mode mode, int profileTokens, int preloadNotes, int searchK, int candidates,
                                 double forgetSimilarity) {
        public enum Mode { PROFILE_AND_SEARCH, SEARCH_ONLY }
    }

    /** The hosts the browser may load pages from (GET only). */
    public record Egress(List<String> allowedHosts) { }

    /**
     * @param seed                  install the demo's people (agent.people.users) and the world's sites on start
     * @param today                 the world's date (blank: the system date); the demo and the tests pin it
     * @param calendarKeyRetention  how long the calendar API remembers an idempotency key
     */
    public record WorldSettings(boolean seed, String today, Duration calendarKeyRetention) { }

    public record Identity(String jwtSecret, Duration tokenTtl, boolean devTokens) {

        @Override
        public String toString() {
            return "Identity[" + tokenTtl + ", devTokens=" + devTokens + "]"; // the secret stays out of every log
        }
    }

    public record People(List<String> users, List<String> reviewers) { }

    public record Evals(String outputDir, BigDecimal budgetUsd, Duration trialTimeout) { }
}
