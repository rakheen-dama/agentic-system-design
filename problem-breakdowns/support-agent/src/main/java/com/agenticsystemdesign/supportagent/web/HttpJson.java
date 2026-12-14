package com.agenticsystemdesign.supportagent.web;

import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * The HTTP API speaks snake_case ({@code case_id}, {@code client_message_id}), like the event payloads. Only the
 * server's JSON converter changes: the app's own {@link JsonMapper} (Temporal payloads, stored JSON, the model's tool
 * results) and the clients' converters keep their settings.
 */
@Configuration(proxyBeanMethods = false)
class HttpJson {

    @Bean
    ServerHttpMessageConvertersCustomizer snakeCaseJson(JsonMapper app) {
        JsonMapper snakeCase = app.rebuild().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
        return converters -> converters.withJsonConverter(new JacksonJsonHttpMessageConverter(snakeCase));
    }
}
