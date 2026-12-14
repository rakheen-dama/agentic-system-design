package com.agenticsystemdesign.incidentinvestigationagent.catalog;

import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ReadTools;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolArguments.Args;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolResult;
import com.agenticsystemdesign.incidentinvestigationagent.tools.Window;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldClock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * The on-call engineer's head start, looked up by the harness before the lead's first step: the alerting service's
 * names in each system, its one-hop dependencies, the changes to it and to them in the last two hours, and notes
 * from confirmed past incidents (hints, labelled as such). Each lookup goes through the same read tools the agent
 * has and is saved as evidence by author {@code harness}, once (a retried activity gets the same rows), so the lead
 * can cite it like anything it found itself.
 */
@Component
public class HeadStart {

    public static final String AUTHOR = "harness";
    private static final int CHANGES_FROM_MIN = -120;

    private final Catalog catalog;
    private final ReadTools tools;
    private final WorldClock clock;

    HeadStart(Catalog catalog, ReadTools tools, WorldClock clock) {
        this.catalog = catalog;
        this.tools = tools;
        this.clock = clock;
    }

    /** The preload block (plain text, evidence ids quoted) for this investigation's alerting service. */
    public String build(ToolContext ctx, String service, String alertSummary) {
        if (catalog.service(service).isEmpty()) {
            return "Head start: the catalog has no service '%s'. Catalog ids: %s.".formatted(service,
                    String.join(", ", catalog.allIds()));
        }
        Args args = Args.of(Map.of("service", service));
        List<String> scope = new ArrayList<>(List.of(service));
        catalog.dependencies(service).forEach(r -> scope.add(r.target()));
        Window recent = Window.of(CHANGES_FROM_MIN, 0, ctx.alertAt(), ctx.realm().asOf(clock.now()));
        return "Head start: what the harness looked up before your first step (cite these evidence ids).\n\n"
                + String.join("\n\n",
                saved(ctx, "get_service_context", tools.run(ctx, "get_service_context", args)),
                saved(ctx, "get_dependencies", tools.run(ctx, "get_dependencies", args)),
                saved(ctx, "get_recent_changes", tools.changes(ctx, scope, recent)),
                saved(ctx, "find_notes", tools.notes(ctx, service, alertSummary)));
    }

    private String saved(ToolContext ctx, String tool, ToolResult result) {
        Evidence e = tools.save(ctx, AUTHOR, tool, result, AUTHOR + "/head-start/" + tool);
        return Evidence.quoted(e.seq()) + " " + e.body();
    }
}
