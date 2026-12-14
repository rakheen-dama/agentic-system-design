package com.agenticsystemdesign.incidentinvestigationagent.tools;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Which tools each author kind may call through the {@link ToolRunner}. Pure.
 *
 * <p>Guarantee: <b>deny by default</b>. A tool runs only if it is listed for the caller's kind; anything else (a
 * control tool that belongs to the loop, a misspelling, a tool that would change production) is REFUSED. No author has
 * a tool that writes: the runner has none to offer, and the worker's credential can only read.
 */
public final class ToolGate {

    /** The read tools, in the order every prompt lists them (a stable, cacheable prefix). */
    public static final List<String> READ_TOOLS = List.of("query_metrics", "get_errors", "search_logs",
            "get_log_group", "get_recent_changes", "get_commit_diff", "get_service_context", "get_dependencies",
            "get_evidence");

    private static final Map<AuthorKind, List<String>> ALLOWED = new EnumMap<>(Map.of(
            AuthorKind.LEAD, READ_TOOLS,
            AuthorKind.SUBAGENT, READ_TOOLS,
            AuthorKind.VERIFIER, READ_TOOLS));

    private ToolGate() { }

    public static List<String> toolsFor(AuthorKind kind) {
        return ALLOWED.getOrDefault(kind, List.of());
    }

    public static boolean allows(AuthorKind kind, String tool) {
        return toolsFor(kind).contains(tool);
    }

    /** What a refused caller reads: not a tool it can run here, and the ones it can. */
    public static String refusal(AuthorKind kind, String tool) {
        return "'%s' is not a read tool you can call. Your read tools: %s.".formatted(tool,
                String.join(", ", toolsFor(kind)));
    }
}
