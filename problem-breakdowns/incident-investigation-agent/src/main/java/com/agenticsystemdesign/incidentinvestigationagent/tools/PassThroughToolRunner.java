package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.catalog.Catalog;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.ServiceInfo;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceDraft;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceStore;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Change;
import com.agenticsystemdesign.incidentinvestigationagent.sources.SourceUnavailableException;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Sources;
import com.agenticsystemdesign.incidentinvestigationagent.sources.SourcesFactory;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome.Status;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Placeholder (WP0): runs the read tools against {@link Sources} with no gate and no shaping. The raw result (all
 * 12,000 log lines' worth of JSON, if that is what matched) is saved as evidence and returned. WP-A replaces it with
 * the gated, shaping runner; nothing else depends on this class.
 */
@Component
public class PassThroughToolRunner implements ToolRunner {

    private static final int LOG_LIMIT = 200;

    private final SourcesFactory sources;
    private final Catalog catalog;
    private final EvidenceStore evidence;
    private final JsonMapper json;

    PassThroughToolRunner(SourcesFactory sources, Catalog catalog, EvidenceStore evidence, JsonMapper json) {
        this.sources = sources;
        this.catalog = catalog;
        this.evidence = evidence;
        this.json = json;
    }

    @Override
    public ToolOutcome run(ToolContext ctx, ToolCall call) {
        JsonNode args;
        try {
            args = json.readTree(call.arguments().isBlank() ? "{}" : call.arguments());
        } catch (tools.jackson.core.JacksonException e) {
            return new ToolOutcome(call.id(), call.name(), Status.INVALID, "arguments are not JSON", List.of());
        }
        Sources src = sources.forRealm(ctx.realm());
        Instant from = minute(ctx, args, "from_min", -60);
        Instant to = minute(ctx, args, "to_min", 60);
        try {
            Object result = switch (call.name()) {
                case "query_metrics" -> src.metrics(text(args, "service"), text(args, "metric"), from, to);
                case "get_errors" -> src.errors(service(args).sentryProject(), from, to);
                case "search_logs" -> src.logs(service(args).logStream(), text(args, "contains"), text(args, "level"),
                        from, to, LOG_LIMIT);
                case "get_recent_changes" -> src.changes(text(args, "service"), from, to);
                case "get_commit_diff" -> commitDiff(src, ctx, text(args, "change_id"));
                case "get_service_context" -> service(args);
                case "get_dependencies" -> Map.of("dependencies", catalog.dependencies(text(args, "service")),
                        "dependents", catalog.dependents(text(args, "service")));
                case "get_evidence" -> evidence.get(ctx.investigationId(),
                        Evidence.parseRef(text(args, "evidence_id"))).map(Evidence::body).orElse("no such evidence");
                default -> null;
            };
            if (result == null) {
                return new ToolOutcome(call.id(), call.name(), Status.REFUSED, "unknown tool " + call.name(),
                        List.of());
            }
            String body = result instanceof String s ? s : json.writeValueAsString(result);
            return saved(ctx, call, args, from, to, body, false);
        } catch (SourceUnavailableException e) {
            return saved(ctx, call, args, from, to, "UNAVAILABLE: " + e.getMessage(), true);
        } catch (IllegalArgumentException e) {
            return new ToolOutcome(call.id(), call.name(), Status.INVALID, e.getMessage(), List.of());
        }
    }

    private ToolOutcome saved(ToolContext ctx, ToolCall call, JsonNode args, Instant from, Instant to, String body,
                              boolean unavailable) {
        Evidence e = evidence.append(new EvidenceDraft(ctx.investigationId(), ctx.author(), call.name(), call.name(),
                args.toString(), from, to, call.name() + " " + args, body, null, false, unavailable));
        return new ToolOutcome(call.id(), call.name(), unavailable ? Status.UNAVAILABLE : Status.OK,
                "\"" + e.ref() + "\": " + body, List.of(e.seq()));
    }

    private Object commitDiff(Sources src, ToolContext ctx, String changeId) {
        Change change = src.changes(null, Instant.EPOCH, ctx.alertAt().plusSeconds(86_400)).stream()
                .filter(c -> c.changeId().equals(changeId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no change " + changeId));
        if (change.ref() == null || !change.ref().contains("@")) {
            return "change " + changeId + " has no commit";
        }
        String[] ref = change.ref().split("@", 2);
        return src.commitDiff(ref[0], ref[1]).map(c -> (Object) c).orElse("commit not found");
    }

    private ServiceInfo service(JsonNode args) {
        String id = text(args, "service");
        return catalog.service(id).orElseThrow(() -> new IllegalArgumentException("unknown service " + id));
    }

    private static String text(JsonNode args, String field) {
        JsonNode v = args.path(field);
        return v.isMissingNode() || v.isNull() ? null : v.asString();
    }

    private static Instant minute(ToolContext ctx, JsonNode args, String field, int fallback) {
        JsonNode v = args.path(field);
        return ctx.alertAt().plusSeconds(60L * (v.isNumber() ? v.asInt() : fallback));
    }
}
