package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties.RoleModel;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * The gateway and its parts: one adapter per provider and model the profiles name (two roles, or two profiles, on
 * the same local model share one adapter, so Ollama keeps one model loaded), the budget ledger and the price table.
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

    /** Every profile's routes; a scripted profile only when it is the active one (tests), never beside real models. */
    @Bean
    ModelRoutes modelRoutes(AgentProperties props, RestClient.Builder restClient, JsonMapper json,
                            ObjectProvider<ScriptedModel> scripted) {
        Map<String, ModelAdapter> adapters = new HashMap<>();
        Map<String, Map<String, RoleModel>> profiles = new LinkedHashMap<>(props.model().profiles());
        if (scripted.getIfAvailable() == null) {
            profiles.values().removeIf(t -> t.values().stream().anyMatch(m -> "scripted".equals(m.provider())));
        }
        return ModelRoutes.build(props.model().profile(), profiles,
                m -> adapters.computeIfAbsent(m.provider() + "/" + m.model(),
                        k -> adapter(m, props, restClient, json, scripted)),
                AnthropicCredentials.present(System.getenv(), Path.of(System.getProperty("user.home"))));
    }

    /** Routes each call by its investigation's profile: the part of {@code investigations.version} before '+'. */
    @Bean
    ModelGateway modelGateway(ModelRoutes routes, BudgetLedger budgets, PriceTable prices, AgentProperties props,
                              JdbcClient jdbc) {
        Map<String, String> frozen = new ConcurrentHashMap<>(); // a version never changes after intake
        Function<String, String> profileOf = inv -> frozen.computeIfAbsent(inv, i -> jdbc.sql(
                        "select split_part(version, '+', 1) from investigations where id = :i")
                .param("i", i).query(String.class).optional().orElse(routes.profile()));
        return new ModelGateway(routes, budgets, prices, props.retry(), props.context().contextWindow(), profileOf);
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
