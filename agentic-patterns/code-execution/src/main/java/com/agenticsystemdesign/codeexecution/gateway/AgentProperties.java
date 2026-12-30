package com.agenticsystemdesign.codeexecution.gateway;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code agent.*} settings in application.yaml. Only {@link GatewayConfig} reads them. The classes it builds refuse
 * a budget, step cap, window or price that isn't a finite number above zero, so the app doesn't start with one.
 *
 * @param budgetUsd the most one run may spend; Claude has its own
 * @param maxSteps  the most model calls one run may make, retries included
 */
@ConfigurationProperties("agent")
public record AgentProperties(ModelSettings model, Ollama ollama, Anthropic anthropic, double budgetUsd, int maxSteps,
                              Duration connectTimeout, Duration responseTimeout, Retry retry) {

    /** For the configured provider. */
    public int wideWindow() {
        return isClaude() ? anthropic.wideWindow() : model.wideWindow();
    }

    /** For the configured provider: the most that one run may spend. */
    public double runBudgetUsd() {
        return isClaude() ? anthropic.budgetUsd() : budgetUsd;
    }

    private boolean isClaude() {
        return model.provider().equals("anthropic");
    }

    /**
     * @param contextWindow input plus reply, in tokens
     * @param wideWindow    the same for the version that reads every row; Claude has its own
     */
    public record ModelSettings(String provider, String name, int contextWindow, int wideWindow, Price price) { }

    public record Ollama(String baseUrl) {

        @Override
        public String toString() {
            return "Ollama[]"; // a URL can hold a password
        }
    }

    /** Claude's tokens are counted higher before a call, so it gets a window and a budget of its own. */
    public record Anthropic(String apiKey, String baseUrl, String name, int wideWindow, double budgetUsd) {

        @Override
        public String toString() {
            return "Anthropic[" + name + "]"; // the key stays out of every log
        }
    }
}
