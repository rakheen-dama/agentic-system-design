package com.agenticsystemdesign.exceptionhandlingrecovery.gateway;

import com.agenticsystemdesign.exceptionhandlingrecovery.run.Runs;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Builds one model, one gateway in front of it, and the runs that pay for its calls. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AgentProperties.class)
class GatewayConfig {

    @Bean
    ModelAdapter modelAdapter(AgentProperties agent, RestClient.Builder restClient, JsonMapper json) {
        AgentProperties.ModelSettings model = agent.model();
        return switch (model.provider()) {
            case "scripted" -> new ScriptedModel();
            case "ollama" -> new OllamaModel(restClient, json, agent.ollama().baseUrl(), model.name(),
                    model.contextWindow(), agent.connectTimeout(), agent.responseTimeout());
            // Never a silent fallback: whoever asked for another provider should learn that it isn't there.
            default -> throw new IllegalStateException("agent.model.provider is '" + model.provider()
                    + "', but this module has adapters for scripted and ollama only; "
                    + "start it with AGENT_MODEL_PROVIDER=ollama");
        };
    }

    @Bean
    ModelGateway modelGateway(ModelAdapter adapter, AgentProperties agent) {
        return new ModelGateway(adapter, agent.model().price(), agent.model().contextWindow(), agent.retry());
    }

    @Bean
    Runs runs(AgentProperties agent) {
        return new Runs(agent.budgetUsd(), agent.maxSteps());
    }
}
