package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.Catalog;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.Notes;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.Relationship;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.ServiceInfo;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceDraft;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceStore;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Change;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Commit;
import com.agenticsystemdesign.incidentinvestigationagent.sources.LogPage;
import com.agenticsystemdesign.incidentinvestigationagent.sources.SourceUnavailableException;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Sources;
import com.agenticsystemdesign.incidentinvestigationagent.sources.SourcesFactory;
import com.agenticsystemdesign.incidentinvestigationagent.tools.LogGroups.Group;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ResultShaper.Shaped;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolArguments.Args;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldClock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs a checked read call: maps the catalog id to the source's own names (Sentry project, log stream, repo), reads
 * {@link Sources} with the worker's READ credential, and shapes the answer. A source that is down gives an
 * unavailable result, never an exception and never an empty answer. The checks that need the catalog or this
 * investigation (a metric the service exports, a log group or change id it has seen) are made here, before any source
 * answers: a failed one is the model's to repair ({@link InvalidToolCall}), not a quiet "nothing found".
 */
@Component
public class ReadTools {

    /** Lines read for grouping; a search that matches more says it grouped only these. */
    static final int LOG_FETCH = 20_000;
    /** Room left in the result cap for the {@code "ev-12" } prefix. */
    private static final int PREFIX_TOKENS = 8;
    private static final Duration CHANGE_LOOKBACK = Duration.ofDays(7);

    private final SourcesFactory sources;
    private final Catalog catalog;
    private final Notes notes;
    private final EvidenceStore evidence;
    private final ToolCatalog definitions;
    private final WorldClock clock;
    private final JsonMapper json;
    private final ResultShaper shaper;

    ReadTools(SourcesFactory sources, Catalog catalog, Notes notes, EvidenceStore evidence,
              ToolCatalog definitions, WorldClock clock, JsonMapper json, AgentProperties properties) {
        this.sources = sources;
        this.catalog = catalog;
        this.notes = notes;
        this.evidence = evidence;
        this.definitions = definitions;
        this.clock = clock;
        this.json = json;
        this.shaper = new ResultShaper(properties.context().resultTokens() - PREFIX_TOKENS);
    }

    public ToolResult run(ToolContext ctx, String tool, Args args) {
        return switch (tool) {
            case "query_metrics" -> {
                ServiceInfo s = service(args);
                yield metrics(ctx, s, metric(s, args.text("metric")), window(ctx, args));
            }
            case "get_errors" -> errors(ctx, service(args), window(ctx, args));
            case "search_logs" -> logs(ctx, service(args), args.text("contains"), args.text("level"),
                    window(ctx, args));
            case "get_log_group" -> logGroup(ctx, args.text("group_id"), page(args));
            case "get_recent_changes" -> changes(ctx,
                    args.text("service") == null ? List.of() : List.of(args.text("service")), window(ctx, args));
            case "get_commit_diff" -> commit(ctx, args.text("change_id"), page(args));
            case "get_service_context" -> context(service(args));
            case "get_dependencies" -> dependencies(service(args));
            default -> throw new InvalidToolCall("'" + tool + "' is not a read tool");
        };
    }

    /**
     * Saves a result as evidence before anyone sees it: the harness writes evidence, the model never does. Once per
     * {@code callKey}: a retried activity gets the row its first attempt saved.
     */
    public Evidence save(ToolContext ctx, String author, String tool, ToolResult r, String callKey) {
        return evidence.append(new EvidenceDraft(ctx.investigationId(), author, tool, r.source(),
                json.writeValueAsString(r.query()), r.from(), r.to(), r.shaped().headline(), r.shaped().body(),
                r.link(), r.shaped().truncated(), r.unavailable(), callKey));
    }

    /** Changes on any of {@code services} (all services if empty). */
    public ToolResult changes(ToolContext ctx, List<String> services, Window w) {
        String scope = services.isEmpty() ? "all services" : String.join(", ", services);
        String moreArgs = services.size() == 1 ? "\"service\":\"" + services.getFirst() + "\"," : "";
        return answer("changes", query("services", services.isEmpty() ? null : services), w,
                "https://deploys.marlow.example/changes?from=%s&to=%s".formatted(w.from(), w.to()),
                "get_recent_changes " + scope, () -> shaper.changes(scope, moreArgs, w,
                        src(ctx).changes(services.size() == 1 ? services.getFirst() : null, w.from(), w.to())
                                .stream().filter(c -> services.isEmpty() || services.contains(c.service())).toList(),
                        ctx.alertAt()));
    }

    /** Notes from confirmed past incidents of the service, as of the investigation's clock. */
    public ToolResult notes(ToolContext ctx, String service, String text) {
        return new ToolResult("notes", query("service", service, "text", text), null, now(ctx),
                shaper.notes(service, notes.find(service, text, now(ctx), 3)), null, false);
    }

    private ToolResult metrics(ToolContext ctx, ServiceInfo s, String metric, Window w) {
        String link = "https://metrics.marlow.example/graph?job=%s&series=%s&from=%s&to=%s".formatted(s.metricsJob(),
                metric, w.from(), w.to());
        return answer("metrics", query("service", s.serviceId(), "job", s.metricsJob(), "metric", metric), w, link,
                "query_metrics " + s.serviceId() + " " + metric, () -> shaper.metrics(s.serviceId(), metric, w,
                        src(ctx).metrics(s.serviceId(), metric, w.from(), w.to()), ctx.alertAt()));
    }

    private ToolResult errors(ToolContext ctx, ServiceInfo s, Window w) {
        String title = "get_errors " + s.serviceId();
        if (s.sentryProject() == null) {
            String headline = title + ": no error tracker project";
            return new ToolResult("errors", query("service", s.serviceId()), w.from(), w.to(), new Shaped(headline,
                    headline + "\nIts failures show in its logs (search_logs) and metrics (query_metrics).", false),
                    null, false);
        }
        return answer("errors", query("service", s.serviceId(), "project", s.sentryProject()), w,
                "https://errors.marlow.example/%s/issues?from=%s&to=%s".formatted(s.sentryProject(), w.from(), w.to()),
                title, () -> shaper.errors(s.serviceId(), s.sentryProject(), w,
                        src(ctx).errors(s.sentryProject(), w.from(), w.to()), ctx.alertAt()));
    }

    private ToolResult logs(ToolContext ctx, ServiceInfo s, String contains, String level, Window w) {
        String shown = contains == null ? "" : ResultShaper.line(contains).replace('"', '\'');
        String filter = (level == null ? "" : " " + level)
                + (contains == null ? "" : " containing \"" + (shown.length() > 40 ? shown.substring(0, 40) + "..."
                : shown) + "\"");
        return answer("logs", query("service", s.serviceId(), "stream", s.logStream(), "level", level,
                        "contains", contains), w,
                "https://logs.marlow.example/explore?stream=%s&from=%s&to=%s".formatted(s.logStream(), w.from(),
                        w.to()),
                "search_logs " + s.serviceId(), () -> shaper.logs(s.serviceId(), s.logStream(), filter, w,
                        src(ctx).logs(s.logStream(), contains, level, w.from(), w.to(), LOG_FETCH), ctx.alertAt()));
    }

    /** Re-runs the search that showed the group (same stream, filters and range: the same lines) and pages it. */
    private ToolResult logGroup(ToolContext ctx, String groupId, int page) {
        Evidence search = evidence.list(ctx.investigationId()).stream()
                .filter(e -> e.tool().equals("search_logs") && !e.unavailable()
                        && e.body().contains("\"" + groupId + "\""))
                .reduce((first, second) -> second)
                .orElseThrow(() -> new InvalidToolCall(("No log group '%s' in this investigation's searches: group "
                        + "ids come from search_logs results").formatted(ResultShaper.safe(groupId))));
        JsonNode q = json.readTree(search.queryJson());
        String stream = text(q, "stream");
        String level = text(q, "level");
        String contains = text(q, "contains");
        Window w = Window.between(search.rangeStart(), search.rangeEnd(), ctx.alertAt(), "");
        return answer("logs", query("group_id", groupId, "search", search.ref(), "stream", stream, "level", level,
                        "contains", contains), w,
                "https://logs.marlow.example/explore?stream=%s&from=%s&to=%s".formatted(stream, w.from(), w.to()),
                "get_log_group " + groupId, () -> {
                    LogPage lines = src(ctx).logs(stream, contains, level, w.from(), w.to(), LOG_FETCH);
                    Group g = LogGroups.group(stream, lines.lines()).stream()
                            .filter(x -> x.id().equals(groupId)).findFirst()
                            .orElseThrow(() -> new InvalidToolCall("Log group " + groupId + " is empty now"));
                    return shaper.logGroup(g, text(q, "service"), search.ref(), page, ctx.alertAt());
                });
    }

    private ToolResult commit(ToolContext ctx, String changeId, int page) {
        Sources src = src(ctx);
        return answer("code", query("change_id", changeId), null,
                "https://deploys.marlow.example/changes/" + ResultShaper.safe(changeId),
                "get_commit_diff " + ResultShaper.safe(changeId), () -> {
                    Change change = src.changes(null, ctx.alertAt().minus(CHANGE_LOOKBACK), now(ctx)).stream()
                            .filter(c -> c.changeId().equalsIgnoreCase(changeId)).reduce((a, b) -> b)
                            .orElseThrow(() -> new InvalidToolCall(("No change '%s' up to now: change ids come from "
                                    + "get_recent_changes").formatted(ResultShaper.safe(changeId))));
                    String[] ref = change.ref() == null ? new String[0] : change.ref().split("@", 2);
                    Optional<Commit> commit = ref.length == 2 ? src.commitDiff(ref[0], ref[1]) : Optional.empty();
                    if (commit.isEmpty()) {
                        String headline = "get_commit_diff %s: no commit visible behind this %s change".formatted(
                                ResultShaper.safe(change.changeId()), ResultShaper.safe(change.kind()));
                        return new Shaped(headline, headline + "\n" + Untrusted.NOTICE + "\n" + Untrusted.wrap(
                                "changes", "before: " + ResultShaper.line(change.before()) + " | after: "
                                        + ResultShaper.line(change.after())), false);
                    }
                    return shaper.commit(change, commit.get(), page, ctx.alertAt());
                });
    }

    private ToolResult context(ServiceInfo s) {
        String headline = "get_service_context %s: %s, owned by %s".formatted(s.serviceId(), s.displayName(),
                s.ownerChannel());
        String body = headline + """

                errors: error tracker project %s; logs: stream %s; metrics: job %s; code: repo %s; deploys: pipeline %s
                metrics for query_metrics: %s
                Tools take the catalog id %s; the harness maps it to these names.""".formatted(s.sentryProject(),
                s.logStream(), s.metricsJob(), s.repo(), s.pipeline(), series(s), s.serviceId());
        return new ToolResult("catalog", query("service", s.serviceId()), null, null,
                new Shaped(headline, body, false), "https://catalog.marlow.example/services/" + s.serviceId(), false);
    }

    private ToolResult dependencies(ServiceInfo s) {
        List<Relationship> uses = catalog.dependencies(s.serviceId());
        List<Relationship> usedBy = catalog.dependents(s.serviceId());
        String headline = "get_dependencies %s: depends on %d, %d depend on it".formatted(s.serviceId(), uses.size(),
                usedBy.size());
        String body = headline + "\ndepends on: " + Relationship.describe(uses, Relationship::target)
                + "\ndepended on by: " + Relationship.describe(usedBy, Relationship::source)
                + "\nThe graph is what teams registered: it can miss an edge.";
        return new ToolResult("catalog", query("service", s.serviceId()), null, null,
                new Shaped(headline, body, false), "https://catalog.marlow.example/services/" + s.serviceId(), false);
    }

    private ToolResult answer(String source, Map<String, Object> query, Window w, String link, String title,
                              Supplier<Shaped> read) {
        if (w != null) {
            query.put("from", w.from().toString());
            query.put("to", w.to().toString());
        }
        Instant from = w == null ? null : w.from();
        Instant to = w == null ? null : w.to();
        try {
            return new ToolResult(source, query, from, to, read.get(), link, false);
        } catch (SourceUnavailableException e) {
            return new ToolResult(source, query, from, to, ResultShaper.unavailable(title, w, source), link, true);
        }
    }

    private ServiceInfo service(Args args) {
        return catalog.service(args.text("service"))
                .orElseThrow(() -> new InvalidToolCall("No service '" + args.text("service") + "' in the catalog"));
    }

    /**
     * The service's own spelling of a metric it exports. Which metrics exist depends on the service, so this is checked
     * here, with the catalog at hand, before any source is read: a metric the service doesn't export (another
     * service's, a guess) is the model's mistake to repair, never a "no samples" answer that reads like a quiet metric.
     */
    private String metric(ServiceInfo s, String metric) {
        return definitions.knownSeries(s.serviceId()).stream().filter(m -> m.equalsIgnoreCase(metric)).findFirst()
                .orElseThrow(() -> new InvalidToolCall(("Fix the arguments for query_metrics: 'metric' must be one of "
                        + "%s's metrics: %s (got '%s').").formatted(s.serviceId(), series(s),
                        ResultShaper.safe(metric))));
    }

    private String series(ServiceInfo s) {
        List<String> known = definitions.knownSeries(s.serviceId());
        return known.isEmpty() ? "none" : String.join(", ", known);
    }

    private Window window(ToolContext ctx, Args args) {
        return Window.of(args.integer("from_min"), args.integer("to_min"), ctx.alertAt(), now(ctx));
    }

    private static int page(Args args) {
        return args.integer("page") == null ? 1 : args.integer("page");
    }

    private Instant now(ToolContext ctx) {
        return ctx.realm().asOf(clock.now());
    }

    private Sources src(ToolContext ctx) {
        return sources.forRealm(ctx.realm());
    }

    private static String text(JsonNode q, String field) {
        return q.hasNonNull(field) ? q.get(field).asString() : null;
    }

    private static Map<String, Object> query(Object... pairs) {
        Map<String, Object> q = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] != null) {
                q.put((String) pairs[i], pairs[i + 1]);
            }
        }
        return q;
    }
}
