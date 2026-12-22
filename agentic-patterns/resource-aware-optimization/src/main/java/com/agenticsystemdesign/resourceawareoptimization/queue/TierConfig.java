package com.agenticsystemdesign.resourceawareoptimization.queue;

import com.agenticsystemdesign.resourceawareoptimization.gateway.AgentProperties;
import com.agenticsystemdesign.resourceawareoptimization.gateway.AnthropicModel;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelGateway;
import com.agenticsystemdesign.resourceawareoptimization.gateway.Price;
import com.agenticsystemdesign.resourceawareoptimization.read.Tier;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds the tiers from {@code agent.tiers}. FAST and THINK are one model behind one gateway. HAIKU, when it is on, gets
 * a gateway with its own price; the budget belongs to the run, so it is shared anyway.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TierConfig.TierSettings.class)
class TierConfig {

    @ConfigurationProperties("agent.tiers")
    record TierSettings(Local fast, Local think, Haiku haiku) {

        record Local(int maxOutputTokens) { }

        record Haiku(boolean enabled, String apiKey, String baseUrl, String model, int maxOutputTokens, Price price) {

            @Override
            public String toString() {
                return "Haiku[enabled=" + enabled + ", model=" + model + "]"; // the key stays out of every log
            }
        }
    }

    @Bean
    Tiers tiers(TierSettings settings, ModelGateway local, AgentProperties agent, JsonMapper json) {
        List<Tier> tiers = new ArrayList<>();
        tiers.add(new Tier(Tier.Id.FAST, local, false, settings.fast().maxOutputTokens(), 0.0));
        tiers.add(new Tier(Tier.Id.THINK, local, true, settings.think().maxOutputTokens(), 0.0));
        TierSettings.Haiku haiku = settings.haiku();
        if (haiku.enabled()) {
            if (haiku.apiKey().isBlank()) {
                throw new IllegalStateException("HAIKU_TIER=true needs a key in ANTHROPIC_API_KEY");
            }
            AnthropicModel claude = new AnthropicModel(haiku.apiKey(), haiku.baseUrl(), haiku.model(),
                    agent.responseTimeout(), json);
            ModelGateway gateway = new ModelGateway(claude, haiku.price(), agent.model().contextWindow(), agent.retry());
            tiers.add(new Tier(Tier.Id.HAIKU, gateway, true, haiku.maxOutputTokens(), null)); // takes no temperature
        }
        return new Tiers(tiers);
    }
}
