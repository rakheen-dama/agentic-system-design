package com.agenticsystemdesign.workflows;

import com.agenticsystemdesign.workflows.metered.AgentProperties;
import com.agenticsystemdesign.workflows.metered.MeteredModel;
import com.agenticsystemdesign.workflows.metered.ModelConfig;
import com.agenticsystemdesign.workflows.metered.Run;
import dev.langchain4j.model.chat.ChatModel;
import java.time.Duration;

/** Runs and meters for tests, with the app's prices and room to spare unless a test says otherwise. */
public final class Meters {

    public static final AgentProperties.Price PRICE = new AgentProperties.Price(0.10, 0.50);

    private Meters() { }

    public static Run run() {
        return run(1, Duration.ofMinutes(1));
    }

    public static Run run(double budgetUsd, Duration maxTime) {
        return new Run("test", new AgentProperties.Limits(budgetUsd, 20, maxTime));
    }

    public static MeteredModel meter(ChatModel client, Run run) {
        return meter(client, run, Duration.ofSeconds(30));
    }

    public static MeteredModel meter(ChatModel client, Run run, Duration callLimit) {
        return new MeteredModel(client, run, PRICE, callLimit);
    }

    /** The app's own client, at another address. */
    public static ChatModel client(String url) {
        return ModelConfig.ollama(url, new AgentProperties.Model("qwen3.5:4b", 8192, PRICE),
                Duration.ofMinutes(3));
    }
}
