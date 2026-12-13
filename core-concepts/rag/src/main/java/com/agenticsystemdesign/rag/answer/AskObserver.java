package com.agenticsystemdesign.rag.answer;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Fallback;

/** Sees every finished {@code /ask}: the trace package stores it. Until one exists, nothing is stored. */
@FunctionalInterface
public interface AskObserver {

    void onAsk(AskResult result);

    @Configuration(proxyBeanMethods = false)
    class NoOp {

        @Bean
        @Fallback
        AskObserver noAskObserver() {
            return result -> { };
        }
    }
}
