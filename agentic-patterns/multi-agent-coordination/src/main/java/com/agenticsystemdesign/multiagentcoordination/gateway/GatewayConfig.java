package com.agenticsystemdesign.multiagentcoordination.gateway;

import com.agenticsystemdesign.multiagentcoordination.run.Runs;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Builds the one configured model, its gateway, and the runs that pay for its calls. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AgentProperties.class)
public class GatewayConfig {

    @Bean
    ModelAdapter model(AgentProperties agent, RestClient.Builder restClient, JsonMapper json) {
        AgentProperties.ModelSettings model = agent.model();
        return switch (model.provider()) {
            case "scripted" -> new ScriptedModel();
            case "ollama" -> new OllamaModel(restClient, json, agent.ollama().baseUrl(), model.name(),
                    model.contextWindow(), agent.connectTimeout(), agent.responseTimeout());
            case "anthropic" -> claude(agent, json);
            // Never a silent fallback: whoever asked for another provider should learn that it isn't there.
            default -> throw new IllegalStateException("agent.model.provider is '" + model.provider()
                    + "', but this module has adapters for scripted, ollama and anthropic only");
        };
    }

    private static AnthropicModel claude(AgentProperties agent, JsonMapper json) {
        AgentProperties.Anthropic claude = agent.anthropic();
        if (claude.apiKey() == null || claude.apiKey().isBlank()) {
            throw new IllegalStateException("AGENT_MODEL_PROVIDER=anthropic needs a key in ANTHROPIC_API_KEY");
        }
        return new AnthropicModel(claude.apiKey(), claude.baseUrl(), claude.name(), agent.responseTimeout(), json);
    }

    @Bean
    ModelGateway gateway(ModelAdapter model, AgentProperties agent) {
        return new ModelGateway(model, agent.model().price(), agent.model().contextWindow(), agent.retry());
    }

    @Bean
    Runs runs(AgentProperties agent) {
        return new Runs(agent.budgetUsd(), agent.maxSteps());
    }
}
