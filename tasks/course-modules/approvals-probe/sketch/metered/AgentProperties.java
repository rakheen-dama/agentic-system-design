package com.agenticsystemdesign.approvals.metered;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code agent.*} settings in application.yaml. */
@ConfigurationProperties("agent")
public record AgentProperties(Model model, Ollama ollama, Limits run) {

    public record Model(String name, int contextWindow, Price price) { }

    /** US dollars for a million tokens. A local model gets a shadow price: at 0 no budget is ever reached. */
    public record Price(double input, double output) {
        public Price {
            if (!(input > 0 && output > 0) || Double.isInfinite(input + output)) {
                throw new IllegalArgumentException("a price is a number above 0");
            }
        }
    }

    public record Ollama(String baseUrl) {

        @Override
        public String toString() {
            return "Ollama[]"; // a URL can hold a password
        }
    }

    /** What one run may use at most. */
    public record Limits(double budgetUsd, int maxCalls, Duration maxTime) { }
}
