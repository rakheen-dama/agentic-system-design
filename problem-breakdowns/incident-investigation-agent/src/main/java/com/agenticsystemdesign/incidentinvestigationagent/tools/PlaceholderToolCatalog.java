package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolDefinition;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** WP0 placeholder: the read tools with loose schemas, the same for every author. WP-A replaces it. */
@Component
public class PlaceholderToolCatalog implements ToolCatalog {

    private static final String SERVICE_WINDOW = """
            {"type":"object","properties":{"service":{"type":"string"},"from_min":{"type":"integer"},
             "to_min":{"type":"integer"}},"required":["service"]}""";

    private final List<ToolDefinition> tools;

    public PlaceholderToolCatalog(JsonMapper json) {
        tools = List.of(
                tool(json, "query_metrics", "A metric of a service over a window (minutes relative to the alert).", """
                        {"type":"object","properties":{"service":{"type":"string"},"metric":{"type":"string"},
                         "from_min":{"type":"integer"},"to_min":{"type":"integer"}},"required":["service","metric"]}"""),
                tool(json, "get_errors", "Application exceptions of a service.", SERVICE_WINDOW),
                tool(json, "search_logs", "Log lines of a service.", """
                        {"type":"object","properties":{"service":{"type":"string"},"contains":{"type":"string"},
                         "level":{"type":"string"},"from_min":{"type":"integer"},"to_min":{"type":"integer"}},
                         "required":["service"]}"""),
                tool(json, "get_recent_changes", "Deploys, config and flag changes.", """
                        {"type":"object","properties":{"service":{"type":"string"},"from_min":{"type":"integer"},
                         "to_min":{"type":"integer"}}}"""),
                tool(json, "get_commit_diff", "The diff of a deploy or config change.", """
                        {"type":"object","properties":{"change_id":{"type":"string"}},"required":["change_id"]}"""),
                tool(json, "get_service_context", "Where a service's errors, logs and code live.", """
                        {"type":"object","properties":{"service":{"type":"string"}},"required":["service"]}"""),
                tool(json, "get_dependencies", "What a service calls or uses.", """
                        {"type":"object","properties":{"service":{"type":"string"}},"required":["service"]}"""),
                tool(json, "get_evidence", "An earlier result in full, by evidence id.", """
                        {"type":"object","properties":{"evidence_id":{"type":"string"}},"required":["evidence_id"]}"""));
    }

    @Override
    public List<ToolDefinition> readTools(AuthorKind kind) {
        return tools;
    }

    private static ToolDefinition tool(JsonMapper json, String name, String description, String schema) {
        return new ToolDefinition(name, description, json.readTree(schema));
    }
}
