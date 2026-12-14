package com.agenticsystemdesign.incidentinvestigationagent.sources;

import java.util.List;

/**
 * Raw log lines matching a search, oldest first, at most the limit.
 *
 * @param total how many lines matched in all
 * @param more  whether lines were left out (total &gt; lines)
 */
public record LogPage(List<LogLine> lines, long total, boolean more) { }
