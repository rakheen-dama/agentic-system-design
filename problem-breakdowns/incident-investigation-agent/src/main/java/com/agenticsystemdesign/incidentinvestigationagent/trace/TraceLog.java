package com.agenticsystemdesign.incidentinvestigationagent.trace;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the harness decided and why (a hard limit, a compaction, delegated leads, a verdict), as one SLF4J line on the
 * {@code harness} logger and one {@code trace} row. Labels, counts and ids only: never prompt text or tool output.
 * A refused tool call isn't traced here: its refusal is the call's result, saved in {@code turns} like any other.
 */
@Component
public class TraceLog {

    private static final Logger HARNESS = LoggerFactory.getLogger("harness");

    private final JdbcClient jdbc;
    private final JsonMapper json;

    TraceLog(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void record(String investigationId, String kind, Map<String, ?> data) {
        String body = json.writeValueAsString(data);
        HARNESS.info("investigation={} {} {}", investigationId, kind, body);
        jdbc.sql("insert into trace (investigation_id, kind, data) values (:i, :k, cast(:d as jsonb))")
                .param("i", investigationId).param("k", kind).param("d", body).update();
    }
}
