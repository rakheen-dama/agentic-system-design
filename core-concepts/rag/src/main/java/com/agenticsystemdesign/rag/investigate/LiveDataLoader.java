package com.agenticsystemdesign.rag.investigate;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Loads the stand-in live systems (deploy history, payment deliveries) from {@code fixtures/*.yaml}. Replaces
 * what is there, so it can run again. Called by whoever seeds the demo or a test, not at startup.
 */
@Component
public class LiveDataLoader {

    private static final YAMLMapper YAML = YAMLMapper.builder().build();

    private final JdbcClient jdbc;

    public LiveDataLoader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void load() {
        jdbc.sql("DELETE FROM deploys").update();
        for (JsonNode d : read("fixtures/deploys.yaml").path("deploys")) {
            jdbc.sql("INSERT INTO deploys (service, tag, deployed_at, health, migration) "
                            + "VALUES (?, ?, ?::timestamptz, ?, ?)")
                    .params(d.path("service").asString(), d.path("tag").asString(),
                            d.path("deployed_at").asString(), d.path("health").asString(),
                            d.path("migration").asString())
                    .update();
        }
        jdbc.sql("DELETE FROM payment_deliveries").update();
        for (JsonNode p : read("fixtures/payment-deliveries.yaml").path("deliveries")) {
            jdbc.sql("INSERT INTO payment_deliveries (invoice_id, charge, event, state, attempts) "
                            + "VALUES (?, ?, ?, ?, ?::jsonb)")
                    .params(p.path("invoice_id").asString(), p.path("charge").asString(),
                            p.path("event").asString(), p.path("state").asString(), p.path("attempts").toString())
                    .update();
        }
    }

    private static JsonNode read(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return YAML.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
