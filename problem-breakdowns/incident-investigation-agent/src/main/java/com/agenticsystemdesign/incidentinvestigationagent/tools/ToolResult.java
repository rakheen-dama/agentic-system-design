package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.tools.ResultShaper.Shaped;
import java.time.Instant;
import java.util.Map;

/**
 * One read tool's answer, shaped, before the harness saves it as evidence.
 *
 * @param source      metrics, errors, logs, changes, code, catalog or notes
 * @param query       the query as run: catalog ids mapped to the source's names, times resolved
 * @param from        the range read, or null (catalog lookups)
 * @param unavailable the source didn't answer (the body says so)
 */
public record ToolResult(String source, Map<String, Object> query, Instant from, Instant to, Shaped shaped,
                         String link, boolean unavailable) { }
