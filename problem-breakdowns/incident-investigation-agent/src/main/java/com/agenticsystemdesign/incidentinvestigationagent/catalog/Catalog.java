package com.agenticsystemdesign.incidentinvestigationagent.catalog;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The service catalog and its dependency graph ({@code catalog_services}, {@code catalog_relationships}). Guarantee:
 * tools take catalog ids only (an enum in their schema), and every source-system name comes from here. The graph can
 * be incomplete (an edge nobody registered), so it is a starting point for the investigation, not the truth.
 */
@Component
public class Catalog {

    private final JdbcClient jdbc;

    Catalog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ServiceInfo> service(String serviceId) {
        return jdbc.sql("""
                        select service_id, display_name, sentry_project, log_stream, repo, pipeline, metrics_job,
                               owner_channel
                        from catalog_services where service_id = :id""")
                .param("id", serviceId)
                .query((rs, n) -> new ServiceInfo(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8)))
                .optional();
    }

    /** What {@code serviceId} depends on (one hop). */
    public List<Relationship> dependencies(String serviceId) {
        return edges("source", serviceId);
    }

    /** What depends on {@code serviceId} (one hop). */
    public List<Relationship> dependents(String serviceId) {
        return edges("target", serviceId);
    }

    public List<String> allIds() {
        return jdbc.sql("select service_id from catalog_services order by service_id").query(String.class).list();
    }

    private List<Relationship> edges(String column, String serviceId) {
        return jdbc.sql("select source, target, kind from catalog_relationships where " + column
                        + " = :id order by source, target, kind")
                .param("id", serviceId)
                .query((rs, n) -> new Relationship(rs.getString(1), rs.getString(2),
                        Relationship.Kind.valueOf(rs.getString(3))))
                .list();
    }
}
