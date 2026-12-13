package com.agenticsystemdesign.rag.investigate;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Fallback;

/** Sees every finished investigation: the trace package stores it. Until one exists, nothing is stored. */
@FunctionalInterface
public interface InvestigationObserver {

    void onInvestigation(Investigation investigation);

    @Configuration(proxyBeanMethods = false)
    class NoOp {

        @Bean
        @Fallback
        InvestigationObserver noInvestigationObserver() {
            return investigation -> { };
        }
    }
}
