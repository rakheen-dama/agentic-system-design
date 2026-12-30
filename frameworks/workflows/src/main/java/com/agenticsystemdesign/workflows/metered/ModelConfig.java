package com.agenticsystemdesign.workflows.metered;

import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.ollama.OllamaChatModel;
import java.time.Duration;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The one client of the app. Only a {@link MeteredModel} may call it. */
@Configuration(proxyBeanMethods = false)
public class ModelConfig {

    @Bean
    ChatModel client(AgentProperties agent) {
        return ollama(agent.ollama().baseUrl(), agent.model());
    }

    public static ChatModel ollama(String baseUrl, AgentProperties.Model model) {
        return OllamaChatModel.builder().baseUrl(baseUrl)
                .modelName(model.name())
                .numCtx(model.contextWindow())
                .think(false)
                .timeout(Duration.ofMinutes(3)) // the meter's own limit is shorter
                .maxRetries(0)                  // the meter tries again, and counts it
                // Without it the framework adds a sentence about the JSON it wants to our prompt.
                .supportedCapabilities(Set.of(Capability.RESPONSE_FORMAT_JSON_SCHEMA))
                .build();
    }
}
