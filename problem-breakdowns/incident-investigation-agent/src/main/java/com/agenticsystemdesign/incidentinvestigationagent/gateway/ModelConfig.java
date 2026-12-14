package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties.RoleModel;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * The gateway and its parts: one adapter per provider and model the active profile names (two roles on the same
 * local model share one adapter, so Ollama keeps one model loaded), the budget ledger and the price table.
 */
@Configuration(proxyBeanMethods = false)
public class ModelConfig {

    @Bean
    PriceTable priceTable(AgentProperties props) {
        return new PriceTable(props.pricing());
    }

    @Bean
    BudgetLedger budgetLedger(JdbcClient jdbc, TransactionTemplate tx) {
        return new BudgetLedger(jdbc, tx);
    }

    /** Tests and CI: every role answers from one script, never a real model. */
    @Bean
    @ConditionalOnProperty(name = "agent.model.profile", havingValue = "scripted")
    ScriptedModel scriptedModel() {
        return new ScriptedModel();
    }

    @Bean
    ModelRoutes modelRoutes(AgentProperties props, RestClient.Builder restClient, JsonMapper json,
                            ObjectProvider<ScriptedModel> scripted) {
        String profile = props.model().profile();
        Map<String, ModelAdapter> adapters = new HashMap<>();
        return ModelRoutes.build(profile, props.model().profiles().get(profile),
                m -> adapters.computeIfAbsent(m.provider() + "/" + m.model(),
                        k -> adapter(m, props, restClient, json, scripted)),
                AnthropicCredentials.present(System.getenv(), Path.of(System.getProperty("user.home"))));
    }

    @Bean
    ModelGateway modelGateway(ModelRoutes routes, BudgetLedger budgets, PriceTable prices, AgentProperties props) {
        return new ModelGateway(routes, budgets, prices, props.retry(), props.context().contextWindow());
    }

    private static ModelAdapter adapter(RoleModel m, AgentProperties props, RestClient.Builder restClient,
                                        JsonMapper json, ObjectProvider<ScriptedModel> scripted) {
        return switch (m.provider()) {
            case "scripted" -> scripted.getIfAvailable(ScriptedModel::new);
            case "ollama" -> new OllamaModel(restClient.clone(), json, props.ollama().baseUrl(), m.model(),
                    props.context().contextWindow(), props.connectTimeout(), props.responseTimeout());
            case "anthropic" -> AnthropicModel.fromEnv(m.model(), props.responseTimeout(), json);
            default -> throw new IllegalStateException("Unknown model provider '" + m.provider()
                    + "' (scripted | ollama | anthropic)");
        };
    }
}
