package com.agenticsystemdesign.incidentinvestigationagent.evidence;

import java.time.Instant;

/**
 * What a tool call returned, before the store numbers it. Built by the harness from the source's answer; the model
 * never writes one.
 *
 * @param source      the source system (metrics, errors, logs, changes, code, catalog, sandbox)
 * @param queryJson   the query as run (catalog ids mapped to source names, times resolved), as JSON
 * @param headline    one line for citations and Slack ("checkout-api error ratio 0.4% -> 38% at T-6")
 * @param body        the shaped result the model saw
 * @param link        where a responder can see it in the source system, or null
 * @param truncated   the result was cut to its token cap
 * @param unavailable the source didn't answer (the body says so)
 * @param callKey     the call that produced it ({@code <author>/<call id>}), or null: a retry of that call finds the
 *                    row its first attempt saved instead of adding another
 */
public record EvidenceDraft(String investigationId, String author, String tool, String source, String queryJson,
                            Instant rangeStart, Instant rangeEnd, String headline, String body, String link,
                            boolean truncated, boolean unavailable, String callKey) { }
