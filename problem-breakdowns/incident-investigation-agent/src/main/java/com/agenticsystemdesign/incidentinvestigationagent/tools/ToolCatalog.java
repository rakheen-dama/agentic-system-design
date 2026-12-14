package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.catalog.Catalog;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolDefinition;
import com.agenticsystemdesign.incidentinvestigationagent.sources.LogLevel;
import com.agenticsystemdesign.incidentinvestigationagent.world.Scenario;
import com.agenticsystemdesign.incidentinvestigationagent.world.World;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The read tools as the model sees them: tight schemas a 4B and Haiku can fill. {@code service} is an enum of the
 * catalog's ids (the model never guesses a Sentry project or a log stream), {@code level} an enum of the normalised
 * levels the logs have ({@link LogLevel}), and times are whole minutes relative to the alert (the default window and
 * its limits are said once, in each system prompt). {@code metric} is a plain string: which metrics exist depends on
 * the service, so {@link ReadTools} checks it against {@link #knownSeries} before any source is read, and
 * {@code get_service_context} lists them. The order never changes, so the tools block is a cacheable prefix. The same
 * schemas are what {@link ToolArguments} checks calls against. The loops add their own control tools
 * ({@code ControlTools}).
 */
@Component
public class ToolCatalog {

    private static final String WINDOW = """
            "from_min":{"type":"integer","description":"minutes from the alert; negative = before"},\
            "to_min":{"type":"integer"}""";
    private static final String PAGE = """
            "page":{"type":"integer","minimum":1,"description":"default 1"}""";

    private final Catalog catalog;
    private final JsonMapper json;
    private final Map<String, List<String>> seriesByService = new TreeMap<>();
    private final List<String> levels;

    ToolCatalog(Catalog catalog, World world, JsonMapper json) {
        this.catalog = catalog;
        this.json = json;
        List<Scenario> scenarios = world.scenarios().stream().map(world::scenario).toList();
        Map<String, TreeSet<String>> series = new TreeMap<>();
        scenarios.forEach(s -> s.metrics().forEach(m -> series.computeIfAbsent(m.service(), k -> new TreeSet<>())
                .add(m.series())));
        series.forEach((service, names) -> seriesByService.put(service, List.copyOf(names)));
        this.levels = scenarios.stream().flatMap(s -> s.logs().stream()).map(l -> LogLevel.normalise(l.level()))
                .filter(l -> !l.equals(LogLevel.OTHER)).distinct().sorted().toList();
    }

    public List<ToolDefinition> readTools(AuthorKind kind) {
        Map<String, ToolDefinition> all = definitions();
        return ToolGate.toolsFor(kind).stream().map(all::get).toList();
    }

    public Optional<ToolDefinition> definition(String name) {
        return Optional.ofNullable(definitions().get(name));
    }

    /** The series a service exports: the metrics {@code query_metrics} accepts for it. */
    public List<String> knownSeries(String service) {
        return seriesByService.getOrDefault(service, List.of());
    }

    private Map<String, ToolDefinition> definitions() {
        String service = """
                "service":{"type":"string","enum":%s}"""
                .formatted(json.writeValueAsString(catalog.allIds()));
        String metric = """
                "metric":{"type":"string","description":"one of the service's metrics: see get_service_context or \
                the head start"}""";
        String level = """
                "level":{"type":"string","enum":%s}""".formatted(json.writeValueAsString(levels));
        Map<String, ToolDefinition> tools = new LinkedHashMap<>();
        add(tools, "query_metrics", "One metric of one service over a window, summarised: baseline, now, when it "
                + "changed, min and max.", List.of(service, metric, WINDOW), "service", "metric");
        add(tools, "get_errors", "Exceptions a service reported to the error tracker, grouped: count, first and last "
                + "seen, release, a stack excerpt.", List.of(service, WINDOW), "service");
        add(tools, "search_logs", "A service's log lines grouped by pattern: count, first and last seen, example "
                + "lines. Optional: contains (text), level.", List.of(service, """
                "contains":{"type":"string"}""", level, WINDOW), "service");
        add(tools, "get_log_group", "The lines of one group from a search_logs result, a page at a time.",
                List.of("""
                        "group_id":{"type":"string","description":"e.g. lg-3f9a2c"}""", PAGE), "group_id");
        add(tools, "get_recent_changes", "Deploys, config changes, feature flags and jobs in a window, newest first. "
                + "Leave out service for every service.", List.of(service, WINDOW));
        add(tools, "get_commit_diff", "The commit behind a change: its message and diff.", List.of("""
                "change_id":{"type":"string","description":"from get_recent_changes, e.g. D-12"}""", PAGE),
                "change_id");
        add(tools, "get_service_context", "Where a service's errors, logs, metrics, code and deploys live, and who "
                + "owns it.", List.of(service), "service");
        add(tools, "get_dependencies", "What a service calls or uses, and what calls it (one hop). The graph can "
                + "miss an edge.", List.of(service), "service");
        add(tools, "get_evidence", "An earlier result of this investigation in full, by its evidence id.", List.of("""
                "evidence_id":{"type":"string","description":"e.g. ev-7"}"""), "evidence_id");
        return tools;
    }

    private void add(Map<String, ToolDefinition> tools, String name, String description, List<String> properties,
                     String... required) {
        String schema = "{\"type\":\"object\",\"properties\":{%s},\"required\":%s}".formatted(
                String.join(",", properties), json.writeValueAsString(List.of(required)));
        tools.put(name, new ToolDefinition(name, description, json.readTree(schema)));
    }
}
