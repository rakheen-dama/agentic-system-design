package com.agenticsystemdesign.deepresearchagent.rivals;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The versions to compare with. Each puts many pages into one context, so they get the wide window. */
@Configuration(proxyBeanMethods = false)
class RivalsConfig {

    @Bean
    Rival oneAgent(FrozenWeb web, @Qualifier("wideGateway") ModelGateway gateway) {
        return new OneAgent(false, web, gateway);
    }

    @Bean
    Rival carefulAgent(FrozenWeb web, @Qualifier("wideGateway") ModelGateway gateway) {
        return new OneAgent(true, web, gateway);
    }

    @Bean
    Rival onePrompt(FrozenWeb web, @Qualifier("wideGateway") ModelGateway gateway) {
        return new OnePrompt(web, gateway);
    }
}
