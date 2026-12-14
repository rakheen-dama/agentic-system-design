package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.time.Instant;

/**
 * Who runs a tool call and against what: the investigation, the author ({@code lead}, {@code inv-1-r1-l2},
 * {@code verifier}), its kind, the realm it reads, and the alert time that tool arguments are relative to
 * ({@code from_min: -30} is 30 minutes before the alert).
 */
public record ToolContext(String investigationId, String author, AuthorKind authorKind, Realm realm,
                          Instant alertAt) { }
