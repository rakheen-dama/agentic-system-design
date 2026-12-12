package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import com.agenticsystemdesign.agentsandharnesses.trace.Trace;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Picks the adapter named by {@code agent.model.provider} and puts the gateway in front of it. */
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

    /** Spend is read back from the trace and the cap from the task: both survive a crash and a new worker. */
    @Bean
    RunBudget runBudget(TaskStore tasks) {
        return new RunBudget(new RunBudget.Ledger() {
            @Override
            public double spentUsd(String runId) {
                return tasks.spentUsd(runId);
            }

            @Override
            public double capUsd(String runId) {
                return tasks.budgetUsd(runId);
            }
        });
    }

    @Bean
    ModelGateway modelGateway(ModelAdapter adapter, RunBudget budget, PriceTable prices, AgentProperties props,
                              Trace trace) {
        prices.priceOf(adapter.model()); // fail at startup, not on the first call, if the model has no price
        return new ModelGateway(adapter, budget, prices, props.retry(), trace);
    }
}
