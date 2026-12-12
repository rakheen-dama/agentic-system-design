package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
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

    /** The trace is the ledger: reservations and settled calls, in Postgres, seen by every worker. */
    @Bean
    ModelGateway modelGateway(ModelAdapter adapter, Trace trace, PriceTable prices, AgentProperties props) {
        prices.priceOf(adapter.model()); // fail at startup, not on the first call, if the model has no price
        return new ModelGateway(adapter, trace, prices, props.retry());
    }
}
