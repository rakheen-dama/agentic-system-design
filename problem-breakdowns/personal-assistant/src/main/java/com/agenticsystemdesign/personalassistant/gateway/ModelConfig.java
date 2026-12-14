package com.agenticsystemdesign.personalassistant.gateway;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.trace.TraceLog;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * One adapter, chosen by {@code agent.model.provider}, behind one gateway. Agent, router and memory calls all go
 * through it: one resident local model (CLAUDE.md "Memory"), one budget per task, one trace.
 */
@Configuration(proxyBeanMethods = false)
public class ModelConfig {

    @Bean
    PriceTable priceTable(AgentProperties props) {
        return new PriceTable(props.pricing());
    }

    @Bean
    BudgetLedger budgetLedger(JdbcClient jdbc, org.springframework.transaction.support.TransactionTemplate tx) {
        return new BudgetLedger(jdbc, tx);
    }

    @Bean
    @ConditionalOnProperty(name = "agent.model.provider", havingValue = "ollama")
    OllamaModel ollamaModel(AgentProperties props, RestClient.Builder restClient, JsonMapper json) {
        return new OllamaModel(restClient, json, props.ollama().baseUrl(), props.model().name(),
                props.model().contextWindow(), props.connectTimeout(), props.responseTimeout());
    }

    @Bean
    @ConditionalOnProperty(name = "agent.model.provider", havingValue = "anthropic")
    AnthropicModel anthropicModel(AgentProperties props, JsonMapper json) {
        return AnthropicModel.fromEnv(props.anthropic().model(), props.anthropic().contextWindow(),
                props.responseTimeout(), json);
    }

    /** Tests and CI: answers from a script, never a real model. */
    @Bean
    @ConditionalOnProperty(name = "agent.model.provider", havingValue = "scripted")
    ScriptedModel scriptedModel(AgentProperties props) {
        return new ScriptedModel(props.model().contextWindow());
    }

    @Bean
    ModelGateway modelGateway(ModelAdapter adapter, BudgetLedger budgets, PriceTable prices, AgentProperties props,
                              TraceLog trace) {
        return new ModelGateway(adapter, budgets, prices, props.retry(), trace);
    }
}
