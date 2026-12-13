package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Picks the model adapter by {@code agent.model.provider}: {@code ollama} (the default for demos) or
 * {@code anthropic} (opt-in). With {@code scripted} no adapter is created here: the tests supply their own.
 *
 * <p>Guarantee: the app doesn't start with a model it can't price, since a zero price would switch the budget cap off.
 */
@Configuration(proxyBeanMethods = false)
class ModelAdapters {

    @Bean
    @ConditionalOnProperty(name = "agent.model.provider", havingValue = "ollama")
    OllamaModel ollamaModel(AgentProperties properties) {
        String model = priced(properties, properties.model().name());
        return new OllamaModel(properties.ollama().baseUrl(), model, properties.model().contextWindow(),
                properties.model().think(), properties.connectTimeout(), properties.responseTimeout());
    }

    @Bean
    @ConditionalOnProperty(name = "agent.model.provider", havingValue = "anthropic")
    AnthropicModel anthropicModel(AgentProperties properties) {
        String model = priced(properties, properties.anthropic().model());
        return AnthropicModel.fromEnv(model, properties.anthropic().contextWindow(), properties.responseTimeout());
    }

    private static String priced(AgentProperties properties, String model) {
        new PriceTable(properties.pricing()).priceOf(model);
        return model;
    }
}
