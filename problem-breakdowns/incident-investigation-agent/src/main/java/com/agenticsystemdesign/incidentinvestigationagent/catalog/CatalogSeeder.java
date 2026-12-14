package com.agenticsystemdesign.incidentinvestigationagent.catalog;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * On start ({@code agent.world.seed}): Marlow Market's services and their edges from {@code world/catalog.yaml}.
 * Replaces the graph each time, so an edited file is what the next start sees.
 */
@Component
@Order(0)
@ConditionalOnBooleanProperty("agent.world.seed")
class CatalogSeeder implements ApplicationRunner {

    private static final YAMLMapper YAML = YAMLMapper.builder().build();

    record CatalogFile(List<ServiceEntry> services, List<Relationship> relationships) { }

    record ServiceEntry(String id, String displayName, String sentryProject, String logStream, String repo,
                        String pipeline, String metricsJob, String ownerChannel) { }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    CatalogSeeder(JdbcClient jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    @Override
    public void run(ApplicationArguments args) {
        CatalogFile file = read();
        tx.executeWithoutResult(status -> {
            jdbc.sql("delete from catalog_relationships").update();
            for (ServiceEntry s : file.services()) {
                jdbc.sql("""
                                insert into catalog_services (service_id, display_name, sentry_project, log_stream,
                                                              repo, pipeline, metrics_job, owner_channel)
                                values (:id, :name, :sentry, :logs, :repo, :pipeline, :metrics, :channel)
                                on conflict (service_id) do update set display_name = excluded.display_name,
                                    sentry_project = excluded.sentry_project, log_stream = excluded.log_stream,
                                    repo = excluded.repo, pipeline = excluded.pipeline,
                                    metrics_job = excluded.metrics_job, owner_channel = excluded.owner_channel""")
                        .param("id", s.id()).param("name", s.displayName()).param("sentry", s.sentryProject())
                        .param("logs", s.logStream()).param("repo", s.repo()).param("pipeline", s.pipeline())
                        .param("metrics", s.metricsJob()).param("channel", s.ownerChannel()).update();
            }
            for (Relationship r : file.relationships()) {
                jdbc.sql("insert into catalog_relationships (source, target, kind) values (:s, :t, :k)")
                        .param("s", r.source()).param("t", r.target()).param("k", r.kind().name()).update();
            }
        });
    }

    static CatalogFile read() {
        try (InputStream in = new ClassPathResource("world/catalog.yaml").getInputStream()) {
            return YAML.readValue(in, CatalogFile.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
