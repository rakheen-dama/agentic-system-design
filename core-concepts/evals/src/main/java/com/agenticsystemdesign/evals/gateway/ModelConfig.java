package com.agenticsystemdesign.evals.gateway;

import com.agenticsystemdesign.evals.AgentProperties;
import com.agenticsystemdesign.evals.budget.PriceTable;
import com.agenticsystemdesign.evals.budget.RunBudget;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** One budget ledger and one price table, shared by every model the registry hands out. */
@Configuration(proxyBeanMethods = false)
public class ModelConfig {

    @Bean
    PriceTable priceTable(AgentProperties props) {
        return new PriceTable(props.pricing());
    }

    @Bean
    RunBudget runBudget(AgentProperties props) {
        return new RunBudget(props.budgetUsd(), props.maxSteps());
    }

    @Bean
    ModelRegistry modelRegistry(AgentProperties props, RestClient.Builder restClient, JsonMapper json,
                                RunBudget budget, PriceTable prices, ObjectProvider<CallObserver> observer) {
        return new ModelRegistry(props, restClient, json, budget, prices,
                observer.getIfAvailable(() -> CallObserver.NONE));
    }
}
