package com.agenticsystemdesign.dataanalystagent.oneoff;

import com.agenticsystemdesign.dataanalystagent.gateway.AgentProperties;
import com.agenticsystemdesign.dataanalystagent.gateway.AnthropicModel;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelGateway;
import com.agenticsystemdesign.dataanalystagent.gateway.Price;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Queries are written by the same model as everything else, or by Claude if somebody opts in: real money. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(QueryWriterConfig.Settings.class)
class QueryWriterConfig {

    /** @param model "local" or "haiku" */
    @ConfigurationProperties("agent.one-off")
    record Settings(String model, Haiku haiku) {

        record Haiku(String apiKey, String baseUrl, String name, Price price) {

            @Override
            public String toString() {
                return "Haiku[" + name + "]"; // the key stays out of every log
            }
        }
    }

    @Bean
    QueryWriter queryWriter(Settings settings, ModelGateway local, AgentProperties agent) {
        return switch (settings.model()) {
            case "local" -> new QueryWriter(local);
            case "haiku" -> new QueryWriter(claude(settings.haiku(), agent));
            default -> throw new IllegalStateException("ONE_OFF_MODEL is '" + settings.model()
                    + "', but only local and haiku can write queries");
        };
    }

    private static ModelGateway claude(Settings.Haiku haiku, AgentProperties agent) {
        if (haiku.apiKey().isBlank()) {
            throw new IllegalStateException("ONE_OFF_MODEL=haiku needs a key in ANTHROPIC_API_KEY");
        }
        AnthropicModel model =
                new AnthropicModel(haiku.apiKey(), haiku.baseUrl(), haiku.name(), agent.responseTimeout());
        return new ModelGateway(model, haiku.price(), agent.model().contextWindow(), agent.retry());
    }
}
