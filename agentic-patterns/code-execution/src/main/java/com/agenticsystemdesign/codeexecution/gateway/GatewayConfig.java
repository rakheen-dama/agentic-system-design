package com.agenticsystemdesign.codeexecution.gateway;

import com.agenticsystemdesign.codeexecution.run.Runs;
import java.util.function.IntFunction;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Builds the model behind two gateways that differ in their window only, and the runs that pay for its calls. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AgentProperties.class)
public class GatewayConfig {

    /** The one configured model, for a window of so many tokens. */
    public interface Models extends IntFunction<ModelAdapter> { }

    @Bean
    Models models(AgentProperties agent, RestClient.Builder restClient, JsonMapper json) {
        AgentProperties.ModelSettings model = agent.model();
        return switch (model.provider()) {
            case "scripted" -> {
                ScriptedModel script = new ScriptedModel();
                yield window -> script;
            }
            case "ollama" -> window -> new OllamaModel(restClient, json, agent.ollama().baseUrl(), model.name(), window,
                    agent.connectTimeout(), agent.responseTimeout());
            case "anthropic" -> {
                AnthropicModel claude = claude(agent, json);
                yield window -> claude;
            }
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
    ModelGateway gateway(Models models, AgentProperties agent) {
        return gateway(models, agent, agent.model().contextWindow());
    }

    /** For the version that reads every row: a window that refused them would hide what goes wrong. */
    @Bean
    ModelGateway wideGateway(Models models, AgentProperties agent) {
        return gateway(models, agent, agent.model().wideWindow());
    }

    private static ModelGateway gateway(Models models, AgentProperties agent, int window) {
        return new ModelGateway(models.apply(window), agent.model().price(), window, agent.retry());
    }

    @Bean
    Runs runs(AgentProperties agent) {
        return new Runs(agent.budgetUsd(), agent.maxSteps());
    }
}
