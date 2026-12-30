package com.agenticsystemdesign.workflows.metered;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code agent.*} settings in application.yaml. */
@ConfigurationProperties("agent")
public record AgentProperties(Model model, Ollama ollama, Limits run) {

    public record Model(String name, int contextWindow, MeteredModel.Price price) { }

    public record Ollama(String baseUrl) {

        @Override
        public String toString() {
            return "Ollama[]"; // a URL can hold a password
        }
    }

    /** What one run may use at most. */
    public record Limits(double budgetUsd, int maxCalls, Duration maxTime) { }
}
