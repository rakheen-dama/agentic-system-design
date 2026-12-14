package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolDefinition;
import java.util.List;

/**
 * The read-only tools an author is offered: the definitions the model sees. The loop (WP-B) adds its own control
 * tools ({@code record_finding}, {@code delegate_leads}, {@code conclude}, {@code report_lead}, {@code give_verdict});
 * the {@link ToolRunner} refuses any read tool not offered to that author kind (deny by default).
 *
 * <p>Owned by WP-A. The order of the list is stable, so the tools block of a prompt is a cacheable prefix.
 */
public interface ToolCatalog {

    List<ToolDefinition> readTools(AuthorKind kind);
}
