package com.agenticsystemdesign.contextengineering.gateway;

import com.agenticsystemdesign.contextengineering.AgentProperties;
import com.agenticsystemdesign.contextengineering.budget.PriceTable;
import com.agenticsystemdesign.contextengineering.budget.RunBudget;
import com.agenticsystemdesign.contextengineering.ledger.ContextLedger;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Picks the adapter named by {@code agent.model.provider} and puts the gateway (and the ledger) in front of it. */
@Configuration(proxyBeanMethods = false)
public class ModelConfig {

    @Bean
    ModelAdapter modelAdapter(AgentProperties props, RestClient.Builder restClient, JsonMapper json) {
        return switch (props.model().provider()) {
            case "scripted" -> new ScriptedModel(props.model().contextWindow());
            case "ollama" -> new OllamaModel(restClient, json, props.ollama().baseUrl(), props.model().name(),
                    props.model().contextWindow(), props.connectTimeout(), props.responseTimeout());
            case "anthropic" -> AnthropicModel.fromEnv(props.anthropic().model(), props.anthropic().contextWindow(),
                    props.responseTimeout(), json);
            default -> throw new IllegalStateException(
                    "agent.model.provider must be scripted, ollama or anthropic, not " + props.model().provider());
        };
    }

    @Bean
    PriceTable priceTable(AgentProperties props) {
        return new PriceTable(props.pricing());
    }

    @Bean
    RunBudget runBudget(AgentProperties props) {
        return new RunBudget(props.budgetUsd(), props.maxSteps());
    }

    @Bean
    ContextLedger contextLedger(ModelAdapter adapter) {
        return new ContextLedger(adapter.charsPerToken());
    }

    @Bean
    ModelGateway modelGateway(ModelAdapter adapter, RunBudget budget, PriceTable prices, AgentProperties props,
                              ContextLedger ledger) {
        prices.priceOf(adapter.model()); // fail at startup, not on the first call, if the model has no price
        return new DefaultModelGateway(adapter, budget, prices, props.retry(), DefaultModelGateway.Sleeper.REAL,
                ledger);
    }
}
