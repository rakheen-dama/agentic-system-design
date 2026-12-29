package com.agenticsystemdesign.incidentinvestigationagent.sources.observability;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.Catalog;
import com.agenticsystemdesign.incidentinvestigationagent.sources.FakeSourcesFactory;
import com.agenticsystemdesign.incidentinvestigationagent.sources.SourcesFactory;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import com.agenticsystemdesign.incidentinvestigationagent.world.World;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldClock;
import java.net.http.HttpClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * The switch: with {@code agent.sources.mode=observability} (env {@code AGENT_SOURCES}), the live realms' metrics
 * and logs live in Prometheus and Loki. Every other realm (an eval case's frozen snapshot) keeps the fake sources,
 * so a replay still can't see past its cutoff. Without the property none of this exists and the fake world answers.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "agent.sources", name = "mode", havingValue = "observability")
@EnableScheduling
class ObservabilityConfig {

    @Bean
    @Primary
    SourcesFactory observabilitySources(FakeSourcesFactory fake, Prometheus prometheus, Loki loki, Catalog catalog) {
        return realm -> Realm.isLive(realm.id())
                ? new ObservabilitySources(fake.forRealm(realm), prometheus, loki, catalog, realm)
                : fake.forRealm(realm);
    }

    @Bean
    Prometheus prometheus(AgentProperties props, RestClient.Builder http, JsonMapper json) {
        return new Prometheus(client(http, props.sources(), props.sources().prometheusUrl()), json);
    }

    @Bean
    Loki loki(AgentProperties props, RestClient.Builder http, JsonMapper json) {
        return new Loki(client(http, props.sources(), props.sources().lokiUrl()), json);
    }

    @Bean
    ObservabilityLoader observabilityLoader(World world, Prometheus prometheus, Loki loki, Catalog catalog,
                                            WorldClock clock) {
        return new ObservabilityLoader(world, prometheus, loki, catalog, clock);
    }

    private static RestClient client(RestClient.Builder builder, AgentProperties.Sources props, String baseUrl) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(props.timeout()).build());
        factory.setReadTimeout(props.timeout());
        // No password: it is never sent, and errors quote the URL.
        String url = baseUrl.replaceFirst("^(\\w+://)[^/?#]*@", "$1");
        if (url.contains("@")) { // a password with a / in it, or a path? Nobody can tell, so it isn't quoted
            throw new IllegalArgumentException("A source's URL has an @ behind its host, or no http:// in front. "
                    + "Leave out a user name and password: they are never sent.");
        }
        return builder.clone().baseUrl(url).requestFactory(factory).build();
    }
}
