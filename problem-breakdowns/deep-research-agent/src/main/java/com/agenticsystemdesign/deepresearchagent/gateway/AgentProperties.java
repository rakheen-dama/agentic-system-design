package com.agenticsystemdesign.deepresearchagent.gateway;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code agent.*} settings in application.yaml. Only {@link GatewayConfig} reads them. The classes it builds refuse
 * a budget, step cap, window or price that isn't a finite number above zero, so the app doesn't start with one.
 *
 * @param budgetUsd       the most one run may spend
 * @param maxSteps        the most model calls one run may make, retries included
 * @param responseTimeout the longest one call may take, its whole reply included
 */
@ConfigurationProperties("agent")
public record AgentProperties(ModelSettings model, Ollama ollama, Anthropic anthropic, double budgetUsd, int maxSteps,
                              Duration connectTimeout, Duration responseTimeout, Retry retry) {

    /** What the gateway charges: the price of the Claude model that is asked, or the shadow price. */
    public Price price() {
        return model.provider().equals("anthropic") ? ClaudeModel.named(anthropic.name()).price : model.price();
    }

    /**
     * @param contextWindow input plus reply, in tokens: for the proposer and the reader, who sees one page
     * @param wideWindow    the same for the versions that put many pages into one context
     */
    public record ModelSettings(String provider, String name, int contextWindow, int wideWindow, Price price) { }

    public record Ollama(String baseUrl) {

        @Override
        public String toString() {
            return "Ollama[]"; // a URL can hold a password
        }
    }

    public record Anthropic(String apiKey, String baseUrl, String name) {

        @Override
        public String toString() {
            return "Anthropic[" + name + "]"; // the key stays out of every log
        }
    }
}
